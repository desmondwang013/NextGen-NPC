package llmnpc.brain;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.DoubleSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import llmnpc.brain.gen.TxtBody;

/**
 * Drives our own NpcBody through the bridge (brain/native_body.py). The protocol is the Python
 * brain's file protocol, carried by a Transport: in the game, memory shared with the Lua bridge
 * (BrainLink); in tests, recorded text.
 */
public final class NativeBody implements Body {
    public static final Set<String> MODULES = Set.of("follow", "wait", "rest", "move_to", "move_dir", "fight", "flee", "heal", "overlook",
        "loot_container", "pick_up", "eat", "drink", "sleep", "equip", "give", "take", "wash", "force_open", "get_in", "get_out", "craft", "cook", "forage",
        "build", "barricade", "chop_trees", "scrap_furniture", "take_furniture", "fill_water", "read", "fish", "garden", "trap", "tend_animals", "herd_animals", "slaughter_animals", "haul", "fuel", "drop", "generator", "lights", "journal", "repair", "clean", "unbarricade", "chores", "media");
    public static final Set<String> RULES = Set.of("hold_fire", "targets_in");
    static final int KEEP_LINES = 8;
    static final double SIGHT_TILES = 30.0, PERSON_GAP_TILES = 1.5, FOLLOW_CLOSE_TILES = 3.0, FOLLOW_MOVED_TILES = 1.0,
        FOLLOW_STUCK_SECONDS = 6.0, FOLLOW_STUCK_LIMIT_SECONDS = 60.0;
    static final Map<String, double[]> SCAN_RANGES = new LinkedHashMap<>();
    @SuppressWarnings("unchecked")
    static final Map<String, String> CONTAINER_WORDS = (Map<String, String>) (Map<?, ?>) TxtBody.CONTAINER_WORDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> LOOT_ENDS = (Map<String, String>) (Map<?, ?>) TxtBody.LOOT_ENDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> LOOT_WORDS = (Map<String, String>) (Map<?, ?>) TxtBody.LOOT_WORDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> CARE_RUNNING = (Map<String, String>) (Map<?, ?>) TxtBody.CARE_RUNNING;
    @SuppressWarnings("unchecked")
    static final Map<String, String> CARE_ENDS = (Map<String, String>) (Map<?, ?>) TxtBody.CARE_ENDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> CARE_WORDS = (Map<String, String>) (Map<?, ?>) TxtBody.CARE_WORDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> WOUND_KINDS = (Map<String, String>) (Map<?, ?>) TxtBody.WOUND_KINDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> FACING = (Map<String, String>) (Map<?, ?>) TxtBody.FACING;
    static final List<String> LOOT_MODULES = List.of("loot_container", "pick_up");
    static final List<String> WALK_MODULES = List.of("move_to", "move_dir", "overlook");
    static final List<String> CARE_MODULES = List.of("eat", "drink", "sleep", "equip", "give", "take", "wash");
    static final List<String> JOB_MODULES = List.of("craft", "cook", "forage");
    // Jobs done with the game's own actions (LLMNPC_Work.lua): the module and the bridge's word for it.
    static final Map<String, String> WORK_KINDS = Map.ofEntries(Map.entry("barricade", "barricade"), Map.entry("chop_trees", "chop"),
        Map.entry("scrap_furniture", "scrap"), Map.entry("take_furniture", "lift"), Map.entry("fill_water", "fill"), Map.entry("read", "read"), Map.entry("fish", "fish"),
        Map.entry("garden", "garden"), Map.entry("trap", "trap"), Map.entry("tend_animals", "animals"), Map.entry("herd_animals", "herd"),
        Map.entry("slaughter_animals", "slaughter"), Map.entry("haul", "haul"), Map.entry("fuel", "fuel"), Map.entry("drop", "drop"), Map.entry("generator", "generator"), Map.entry("lights", "lights"), Map.entry("journal", "journal"), Map.entry("repair", "repair"), Map.entry("clean", "clean"), Map.entry("unbarricade", "unbarricade"), Map.entry("media", "media"));
    static final List<String> REFLEXES = List.of("defending", "retreating", "fleeing", "bandaging");

    static {
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtBody.SCAN_RANGES).entrySet()) {
            List<?> v = (List<?>) e.getValue();
            SCAN_RANGES.put((String) e.getKey(), new double[]{Py.toDouble(v.get(0)), Py.toDouble(v.get(1))});
        }
    }

    static ModuleStatus moduleEnd(String module, String result) {
        Object ends = ((Map<?, ?>) TxtBody.MODULE_ENDS).get(module);
        if (ends == null) return null;
        Object st = ((Map<?, ?>) ends).get(result);
        if (st == null) return null;
        List<?> l = (List<?>) st;
        return new ModuleStatus((String) l.get(0), (String) l.get(1));
    }

    static ModuleStatus finished(String result) {
        Object st = ((Map<?, ?>) TxtBody.FINISHED).get(result);
        if (st == null) return null;
        List<?> l = (List<?>) st;
        return new ModuleStatus((String) l.get(0), (String) l.get(1));
    }

    /** Where the lines go: the Lua bridge in the game, text in tests. */
    public interface Transport {
        /** The whole state text, as state.txt held it; null when there is none. */
        String readState();

        /** All chat lines the bridge holds, "<number> <hex> [<hex pointing>]"; null when there are none yet. */
        List<String> readChat();

        /** The last few command lines, "<number> <command>". */
        void writeCommands(List<String> lines);

        default void clear() {}
    }

    // ------------------------------------------------------------------ parsing

    public static String toHex(String text) {
        StringBuilder out = new StringBuilder();
        for (byte b : text.getBytes(StandardCharsets.UTF_8)) out.append(String.format("%02x", b & 0xff));
        return out.toString();
    }

    public static String fromHex(String text) {
        if (text.length() % 2 != 0) throw new IllegalArgumentException("odd hex");
        byte[] bytes = new byte[text.length() / 2];
        for (int i = 0; i < bytes.length; i++) bytes[i] = (byte) Integer.parseInt(text.substring(2 * i, 2 * i + 2), 16);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    public static Map<String, String> parseState(String text) {
        Map<String, String> state = new LinkedHashMap<>();
        for (String line : Narrator.splitlines(text)) {
            String[] p = Py.partition(line, "=");
            if (!p[1].isEmpty()) state.put(p[0], p[2]);
        }
        return state;
    }

    static double num(Map<String, String> state, String key, double dflt) {
        String v = state.get(key);
        if (v == null) return dflt;
        try {
            return Double.parseDouble(Py.strip(v));
        } catch (NumberFormatException e) {
            return dflt;
        }
    }

    static List<Entity> parseZombies(String text) {
        List<Entity> out = new ArrayList<>();
        for (String item : Py.split(text, ";")) {
            if (item.isEmpty()) continue;
            List<String> p = Py.split(item, ":");
            out.add(new Entity("z" + p.get(0), "Z", "zombie", Double.parseDouble(p.get(1)), Double.parseDouble(p.get(2))));
        }
        return out;
    }

    static double[] facingVector(String name) {
        String word = FACING.get(name);
        return word != null ? Contract.DIRECTIONS.get(word) : null;
    }

    static List<Sound> parseSounds(String text) {
        List<Sound> out = new ArrayList<>();
        for (String item : Py.split(text, ";")) {
            if (item.isEmpty()) continue;
            String[] a = Py.rpartition(item, ":");
            String[] b = Py.rpartition(a[0], ":");
            try {
                out.add(new Sound(b[0], Double.parseDouble(Py.strip(b[2])), Double.parseDouble(Py.strip(a[2]))));
            } catch (NumberFormatException e) {
                // skipped
            }
        }
        return out;
    }

    private static final Pattern LOWER_WORDS = Pattern.compile("[a-z]+");

    static List<Entity> parseThings(String text) {
        List<Entity> out = new ArrayList<>();
        for (String item : Py.split(text, ";")) {
            if (item.isEmpty()) continue;
            List<String> parts = new ArrayList<>(Py.split(item, "|"));
            if (parts.size() == 8) parts.add("");
            if (parts.size() != 9) continue;
            String kind = parts.get(0), key = parts.get(1), label = parts.get(2), state = parts.get(7);
            Map<String, Object> facts = new LinkedHashMap<>();
            for (String pair : Py.split(parts.get(8), ",")) {
                if (!pair.contains("=")) continue;
                String[] kv = Py.partition(pair, "=");
                facts.put(kv[0], kv[2]);
            }
            if ((kind.equals("C") || kind.equals("O")) && CONTAINER_WORDS.containsKey(label)) label = CONTAINER_WORDS.get(label);
            if (Py.truthy(facts.get("room"))) facts.put("room", Rooms.roomWords((String) facts.get("room")));
            if (kind.equals("B")) {
                label = Rooms.buildingWords(label);
                if (String.valueOf(facts.getOrDefault("rooms", "")).contains("classroom")) label = "school";
                if (Py.truthy(facts.get("rooms"))) {
                    Matcher m = LOWER_WORDS.matcher((String) facts.get("rooms"));
                    facts.put("rooms", m.replaceAll(r -> Matcher.quoteReplacement(Rooms.roomWords(r.group()))));
                }
            }
            try {
                List<String> actions = new ArrayList<>();
                Object ka = ((Map<?, ?>) TxtBody.KIND_ACTIONS).get(kind);
                if (ka != null) for (Object a : (List<?>) ka) actions.add((String) a);
                if (kind.equals("O") && "yes".equals(facts.get("container"))) actions = new ArrayList<>(List.of("loot_container"));
                if (kind.equals("I") && "yes".equals(facts.get("container")) && !actions.contains("loot_container")) actions.add("loot_container");
                Entity e = new Entity(key, kind, label, Double.parseDouble(Py.strip(parts.get(3))), Double.parseDouble(Py.strip(parts.get(4))));
                e.z = Double.parseDouble(Py.strip(parts.get(5)));
                e.inSight = parts.get(6).equals("1");
                e.state = state;
                e.facts = facts;
                e.actions = actions;
                out.add(e);
            } catch (NumberFormatException exc) {
                // skipped, as Python's ValueError
            }
        }
        return out;
    }

    static List<Object[]> parseHappened(String text, int numbers) {
        List<Object[]> out = new ArrayList<>();
        for (String item : Py.split(text, ";")) {
            if (item.isEmpty()) continue;
            List<String> parts = Py.split(item, "|");
            try {
                List<Object> row = new ArrayList<>();
                row.add(Long.parseLong(Py.strip(parts.get(0))));
                if (parts.size() < 1 + numbers) throw new IndexOutOfBoundsException();
                for (int i = 1; i < 1 + numbers; i++) row.add(parts.get(i));
                for (int i = 1 + numbers; i < parts.size(); i++) row.add(Double.parseDouble(Py.strip(parts.get(i))));
                out.add(row.toArray());
            } catch (NumberFormatException | IndexOutOfBoundsException e) {
                // skipped
            }
        }
        return out;
    }

    static List<String> parseWounds(String text) {
        List<String> out = new ArrayList<>();
        for (String item : Py.split(text, ";")) {
            if (item.isEmpty()) continue;
            List<String> words = Py.split(item);
            if (words.isEmpty()) continue;
            String part = words.get(0);
            Map<String, String> fields = new HashMap<>();
            for (String v : words.subList(1, words.size())) {
                List<String> kv = Py.split(v, "=");
                if (kv.size() == 2) fields.put(kv.get(0), kv.get(1));
            }
            String found = null;
            for (Map.Entry<String, String> e : WOUND_KINDS.entrySet()) {
                double v = 0;
                try {
                    v = Double.parseDouble(fields.getOrDefault(e.getKey(), "0"));
                } catch (NumberFormatException ignored) {
                    // as zero
                }
                if (v > 0) {
                    found = e.getValue();
                    break;
                }
            }
            out.add(part.replace("_", " ") + " " + (found != null ? found : "wound"));
        }
        return out;
    }

    static Object[] parseRoom(String text) {
        List<String> parts = new ArrayList<>();
        String rest = text;
        for (int i = 0; i < 5; i++) {
            String[] p = Py.rpartition(rest, ":");
            if (p[1].isEmpty()) break;
            parts.add(0, p[2]);
            rest = p[0];
        }
        if (parts.size() != 5) return null;
        try {
            Object[] out = new Object[6];
            out[0] = rest;
            for (int i = 0; i < 5; i++) out[i + 1] = Long.parseLong(Py.strip(parts.get(i)));
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    static double[] parseBox(String text) {
        try {
            List<String> parts = Py.split(text, ":");
            if (parts.size() != 4) return null;
            double[] out = new double[4];
            for (int i = 0; i < 4; i++) out[i] = Long.parseLong(Py.strip(parts.get(i)));
            return out;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static Snapshot snapshotFromState(Map<String, String> state) {
        Snapshot s = new Snapshot();
        Object[] room = parseRoom(state.getOrDefault("room", ""));
        s.save = state.getOrDefault("save", "");
        s.room = room;
        s.place = room != null ? Rooms.roomWords((String) room[0])
            : Py.truthy(state.get("area")) ? "outdoors, " + Needs.areaWords(state.get("area")) : "";
        s.asleep = "1".equals(state.get("asleep"));
        s.down = state.getOrDefault("down", "up");
        s.cameTo = state.getOrDefault("came_to", "");
        s.leftCooking = state.getOrDefault("left_cooking", "");
        s.selfCare = state.getOrDefault("self_care", "");
        s.stance = state.getOrDefault("stance", "");
        s.holdBack = "1".equals(state.get("holdback"));
        try {
            s.affinity = Integer.parseInt(state.getOrDefault("affinity", "-1").trim());
        } catch (NumberFormatException exc) {
            s.affinity = -1;
        }
        s.bond = state.getOrDefault("bond", "");
        s.trust = state.getOrDefault("trust", "give/wear");
        s.exchanges = state.getOrDefault("exchanges", "");
        s.worldHours = num(state, "world_hours", -1);
        s.day = num(state, "day", -1);
        s.feeling = Needs.feelingWords(state.getOrDefault("needs", ""));
        s.needs = state.getOrDefault("needs", "");
        s.playerLooks = Needs.looksWords(state.getOrDefault("player_needs", ""));
        s.utilities = Needs.utilityWords(state.getOrDefault("utilities", ""));
        s.playerRoom = parseRoom(state.getOrDefault("player_room", ""));
        s.playerBuilding = parseBox(state.getOrDefault("player_building", ""));
        s.playerYard = state.getOrDefault("player_yard", "");
        s.homeEdit = state.getOrDefault("home_edit", "");
        s.homeZones = state.getOrDefault("home_zones", "");
        s.tick = (long) num(state, "tick", 0);
        s.alive = "1".equals(state.get("alive"));
        s.x = num(state, "x", 0);
        s.y = num(state, "y", 0);
        s.z = num(state, "z", 0);
        s.health = num(state, "health", 1.0);
        s.bleeding = "1".equals(state.get("bleeding"));
        s.playerX = num(state, "player_x", 0);
        s.playerY = num(state, "player_y", 0);
        s.playerZ = num(state, "player_z", 0);
        s.playerHealth = num(state, "player_health", 100.0);
        s.playerName = state.getOrDefault("player_name", "");
        s.playerFemale = "true".equals(state.get("player_female"));
        s.playerHolding = state.get("player_holding");
        s.playerWearing = state.getOrDefault("player_wearing", "").replace("/", ", ");
        s.wearing = state.getOrDefault("wearing", "").replace("/", ", ");
        s.dirt = num(state, "dirt", 0);
        s.weak = "1".equals(state.get("weak"));
        s.riding = state.getOrDefault("riding", "none");
        s.rideWhy = state.getOrDefault("ridewhy", "");
        s.recruited = !"0".equals(state.get("recruited"));
        s.story = state.getOrDefault("story", "");
        s.packEvent = state.getOrDefault("pack_event", "");
        s.chores = fromHex(state.getOrDefault("chores", ""));
        s.choresSaved = fromHex(state.getOrDefault("chores_saved", ""));
        s.routine = fromHex(state.getOrDefault("routine", ""));
        s.packFacts = fromHex(state.getOrDefault("pack_facts", ""));
        s.seen = state.getOrDefault("seen", "");
        s.habits = fromHex(state.getOrDefault("habits", ""));
        s.phase = state.getOrDefault("phase", "");
        s.gesture = state.getOrDefault("gesture", "");
        s.restAsk = state.getOrDefault("rest_ask", "");
        s.journal = state.getOrDefault("journal", "");
        s.build = state.getOrDefault("build", "");
        s.work = state.getOrDefault("work", "");
        s.crowbar = "1".equals(state.get("crowbar"));
        s.leading = state.getOrDefault("leading", "");
        s.playerInSight = "1".equals(state.get("sees_player"));
        s.playerBusy = state.getOrDefault("player_busy", "");
        s.playerCond = state.getOrDefault("player_needs", "");
        s.playerDrive = state.getOrDefault("player_drive", "");
        s.fighting = "1".equals(state.get("fighting"));
        String result = state.get("result");
        s.defending = "defending".equals(result) || "retreating".equals(result);
        s.reflex = result != null && REFLEXES.contains(result) ? result : "";
        s.wounds = parseWounds(state.getOrDefault("wounds", ""));
        s.bandages = (int) num(state, "bandages", 0);
        s.holding = state.getOrDefault("holding", "");
        s.pack = state.getOrDefault("carrying", "").replace("/", ", ");
        s.gameHours = num(state, "game_time", 0);
        s.date = state.getOrDefault("date", "");
        s.weather = Needs.weatherWords(state.getOrDefault("weather", ""));
        s.entities = parseZombies(state.getOrDefault("zombies", ""));
        s.entities.addAll(parseThings(state.getOrDefault("things", "")));
        s.sounds = parseSounds(state.getOrDefault("sounds", ""));
        s.facing = FACING.getOrDefault(state.getOrDefault("facing", ""), "");
        s.bandaged = (int) num(state, "bandaged", 0);
        s.playerBandaged = (int) num(state, "player_bandaged", 0);
        s.kills = parseHappened(state.getOrDefault("kills", ""), 1);
        s.care = parseHappened(state.getOrDefault("care", ""), 3);
        s.playerFacing = facingVector(state.getOrDefault("player_facing", ""));
        s.scanRadius = SIGHT_TILES;
        s.scanRanges = SCAN_RANGES;
        if (state.containsKey("scanned")) {
            Set<String> parts = new LinkedHashSet<>();
            for (String p : Py.split(state.get("scanned"), ",")) if (!p.isEmpty()) parts.add(p);
            s.scanned = parts;
        }
        return s;
    }

    public static Map<String, Object> parsePointing(String text) {
        List<String> parts = Py.split(text, "|");
        // A sixth part "cursor": not a right-click, only what his mouse was over as he spoke. "item:<where>:<name>":
        // an item he right-clicked in an inventory window, his own, hers, or one in a container or on the floor.
        boolean cursor = parts.size() == 6 && parts.get(5).equals("cursor");
        boolean item = parts.size() == 6 && parts.get(5).startsWith("item:");
        if (parts.size() != 5 && !cursor && !item) return null;
        long x, y, z;
        try {
            x = Long.parseLong(Py.strip(parts.get(0)));
            y = Long.parseLong(Py.strip(parts.get(1)));
            z = Long.parseLong(Py.strip(parts.get(2)));
        } catch (NumberFormatException e) {
            return null;
        }
        List<String> names = new ArrayList<>();
        for (String n : Py.split(parts.get(4), ";")) if (!n.isEmpty()) names.add(n);
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("x", x);
        out.put("y", y);
        out.put("z", z);
        out.put("building", parts.get(3));
        out.put("names", names);
        if (cursor) out.put("cursor", true);
        if (item) {
            List<String> it = Py.split(parts.get(5), ":", 2);
            out.put("item", it.size() == 3 ? it.get(2) : "");
            out.put("holder", it.size() >= 2 ? it.get(1) : "there");
        }
        return out;
    }

    // ------------------------------------------------------------------ the body

    public final String npcName;
    final DoubleSupplier clock;
    final Transport transport;
    List<String> lines = new ArrayList<>();
    long nextNumber = 1;
    long ack = 0;
    long spawnToken = 0;
    long chatSeen = 0;
    boolean chatPrimed = false;

    /** In the game the link's chat starts empty with each brain: every line in it is new, none skipped as left over
     *  from an earlier run (that skip is for the chat file a restarted outside brain reads). */
    public void hearFromStart() {
        chatPrimed = true;
    }
    String result = "none";
    public Snapshot snap;
    ModuleCall call;
    long callToken = 0;
    boolean resumeNeeded = false;
    double[] followMark;   // x, y, since when
    boolean followRetried = false;
    double followPatience = FOLLOW_STUCK_SECONDS;
    double walkDistance = 0.0;
    double[] walkGoal;
    ModuleStatus status = new ModuleStatus("running");
    String rulesSent = "";
    String lootReport = "";
    String jobReport = "";

    public NativeBody(Transport transport, String npcName, DoubleSupplier clock) {
        this.transport = transport;
        this.npcName = npcName;
        this.clock = clock;
    }

    @Override
    public Set<String> modules() {
        return MODULES;
    }

    @Override
    public Set<String> rules() {
        return RULES;
    }

    /** Doors a running mission waits on, "x,y,z" to when a check last asked (ms): the game's thread answers in
     * doorStates (NpcBody.watchDoors), since only it may read the world. No answer there: she cannot tell. */
    public static final java.util.concurrent.ConcurrentHashMap<String, Long> doorsAsked = new java.util.concurrent.ConcurrentHashMap<>();
    public static final java.util.concurrent.ConcurrentHashMap<String, Boolean> doorStates = new java.util.concurrent.ConcurrentHashMap<>();

    @Override
    public Boolean doorOpen(double x, double y, double z) {
        String key = (int) Math.floor(x) + "," + (int) Math.floor(y) + "," + (int) Math.floor(z);
        doorsAsked.put(key, System.currentTimeMillis());
        return doorStates.get(key);
    }

    @Override
    public boolean locatesZombies() {
        return true;
    }

    long send(String command) {
        long number = nextNumber++;
        lines.add(number + " " + command);
        if (lines.size() > KEEP_LINES) lines = new ArrayList<>(lines.subList(lines.size() - KEEP_LINES, lines.size()));
        Log.info("body", "cmd " + number + " " + Py.split(command, " ").get(0));
        transport.writeCommands(new ArrayList<>(lines));
        return number;
    }

    @Override
    public Snapshot poll() {
        String text = transport.readState();
        if (text == null) return null;
        Map<String, String> state = parseState(text);
        if (!"1".equals(state.get("end"))) return null;
        long newAck = (long) num(state, "ack", 0);
        if (newAck < ack) {
            lines = new ArrayList<>();
            nextNumber = newAck + 1;
            spawnToken = 0;
            callToken = 0;
            rulesSent = "";
            resumeNeeded = call != null && status.state.equals("running");
        }
        ack = newAck;
        nextNumber = Math.max(nextNumber, ack + 1);
        if (!"1".equals(state.get("npc"))) {
            // Not in the world yet (a new game's Amy waits until her house is loaded): ask again now and then.
            double now = clock.getAsDouble();
            if (spawnToken == 0 || ack >= spawnToken && now - spawnAskedAt >= SPAWN_ASK_EVERY_S) {
                spawnToken = send("spawn " + npcName);
                spawnAskedAt = now;
            }
            return null;
        }
        result = state.getOrDefault("result", "none");
        ladderHeld = "held".equals(state.get("ladder"));
        lootReport = state.getOrDefault("loot", "");
        jobReport = state.getOrDefault("job", "");
        snap = snapshotFromState(state);
        if (resumeNeeded) resumeAfterReload();
        updateStatus();
        noteRideWhy();
        return snap;
    }

    private void resumeAfterReload() {
        resumeNeeded = false;
        if (WALK_MODULES.contains(call.module)) status = new ModuleStatus("failed", "game reloaded");
        else start(call);
    }

    private void updateStatus() {
        if (call == null || !status.state.equals("running")) return;
        if (ack < callToken) return;
        if (call.module.equals("follow")) watchFollow();
        else if (wayIn == 1) updateWayIn();
        else if (LOOT_MODULES.contains(call.module)) updateLoot();
        else if (CARE_MODULES.contains(call.module)) updateCare();
        else if (JOB_MODULES.contains(call.module)) updateJob();
        else if (call.module.equals("build")) updateBuild();
        else if (call.module.equals("chores")) updateChores();
        else if (WORK_KINDS.containsKey(call.module)) updateWork();
        else if (((Map<?, ?>) TxtBody.MODULE_ENDS).containsKey(call.module)) {
            ModuleStatus end = moduleEnd(call.module, result);
            if (end != null) status = end;
        } else if (WALK_MODULES.contains(call.module)) updateWalk();
    }

    /** She stands at a ladder's top because zombies are at its foot: waiting, not stuck (2026-12-22: the follow
     *  failed with "cannot reach the player" and she said there was no ladder). */
    private boolean ladderHeld;

    private void watchFollow() {
        double now = clock.getAsDouble();
        if (result.equals("retrying")) followRetried = true;
        double[] mark = followMark;
        boolean moved = mark != null && Math.hypot(snap.x - mark[0], snap.y - mark[1]) >= FOLLOW_MOVED_TILES;
        boolean close = snap.z == snap.playerZ && Math.hypot(snap.x - snap.playerX, snap.y - snap.playerY) <= FOLLOW_CLOSE_TILES;
        if (mark == null || moved || close || ladderHeld || !snap.reflex.isEmpty()) {
            followMark = new double[]{snap.x, snap.y, now};
            followRetried = false;
            if (moved || close) followPatience = FOLLOW_STUCK_SECONDS;
        } else if (followRetried && now - mark[2] >= followPatience) {
            status = new ModuleStatus("failed", "cannot reach the player");
            followPatience = Math.min(followPatience * 2, FOLLOW_STUCK_LIMIT_SECONDS);
        }
    }

    /**
     * Searching a building from outside it: the search looks for a path to its containers and nothing else, so with
     * the near doors locked it gave up in seconds beside an open one ("no way in", 2026-12-26). Then she goes in the
     * way move_to does (its doors, then its windows), and the search starts once more. 0 not needed, 1 going in, 2 done.
     */
    private int wayIn;
    private String lootCommand = "";

    private void updateWayIn() {
        if (result.equals("window")) {
            status = new ModuleStatus("running", "its doors are shut: you are getting in through a window to search it");
            return;
        }
        ModuleStatus end = result.equals("blocked") ? new ModuleStatus("failed", "") : finished(result);
        if (end == null) {
            status = new ModuleStatus("running", "looking for a way in to search it");
            return;
        }
        wayIn = 2;
        if (end.state.equals("succeeded")) {
            callToken = send(lootCommand);
            status = new ModuleStatus("running", "inside now: starting the search");
            return;
        }
        send("stop");
        status = new ModuleStatus("failed", "searched 0 containers in the building: you found no way in, by a door or a window"
            + " (that is all you know of why); you took nothing");
    }

    private void updateLoot() {
        Map<String, String> report = Needs.fields(lootReport, ",");
        boolean building = call.key != null && call.key.startsWith("b");
        if (!LOOT_ENDS.containsKey(result) && building && !"zombie".equals(report.get("stopped"))) {
            long searched = report.get("searched") == null || report.get("searched").isEmpty() ? 0 : Long.parseLong(report.get("searched"));
            String at = report.getOrDefault("at", "");
            String doing = "searching the building: " + searched + " searched so far"
                + (!at.isEmpty() ? ", going to a " + CONTAINER_WORDS.getOrDefault(at, at) + " now" : "");
            status = new ModuleStatus("running", doing);
            return;
        }
        if (!LOOT_ENDS.containsKey(result) && !"zombie".equals(report.get("stopped")) && call.x != null) {
            double left = Math.hypot(call.x - snap.x, call.y - snap.y);
            // A vehicle is searched from beside its parts, up to about 3.5 tiles from its centre.
            double near = call.key != null && call.key.startsWith("v") ? 3.5 : 2.0;
            String doing = left <= near ? "searching it now" : "on your way there, " + Py.f0(left) + " tiles to go";
            status = new ModuleStatus("running", doing);
            return;
        }
        if ("zombie".equals(report.get("stopped"))) result = "loot_interrupted";
        if (!LOOT_ENDS.containsKey(result)) return;
        if (building && result.equals("loot_unreachable") && wayIn == 0 && call.x != null && call.y != null) {
            wayIn = 1;
            walk(call.x, call.y, call.z);
            status = new ModuleStatus("running", "looking for a way in to search it");
            return;
        }
        String took = report.getOrDefault("took", "").replace("/", ", ");
        boolean looked = List.of("look").equals(call.params.get("priority_tags"));
        String words = looked && result.equals("loot_nothing") ? "you looked inside" : LOOT_WORDS.get(result);
        if (result.equals("loot_nothing") && !looked) {
            Object tagsRaw = call.params.get("priority_tags");
            List<String> tags = new ArrayList<>();
            if (tagsRaw instanceof List<?> l && !l.isEmpty()) for (Object t : l) tags.add(String.valueOf(t));
            else tags = List.of("food", "drink", "medical", "ammo", "weapon");
            words = "nothing in it matched " + String.join(", ", tags) + " (to take one thing, use a word from its name)";
        }
        if (building) {
            long searched = report.get("searched") == null || report.get("searched").isEmpty() ? 0 : Long.parseLong(report.get("searched"));
            words = switch (result) {
                case "loot_done" -> "done";
                case "loot_empty" -> "everything you opened was empty";
                case "loot_unreachable" -> "could not reach any of its containers on your floor: no way in from where you were (that is all you know of why)";
                default -> words.replace("in it", "in them");
            };
            words = "searched " + searched + " container" + (searched != 1 ? "s" : "") + " in the building: " + words;
        }
        if ("parts".equals(report.get("nothing"))) words = "it has no trunk, glovebox or seats left to search (a wreck)";
        // The weights, when one thing was too heavy to add (2026-12-28: "drop something", then drop(heavy) answered
        // "nothing needs dropping", and she kept saying she was too heavy without a number).
        if (result.equals("loot_full") && Py.truthy(report.get("heavy"))) {
            words = "too heavy to add to what you carry: " + report.get("heavy")
                + " (drop things by name to make room, or leave it; a bag marked loot_container you can search where it lies)";
        }
        String detail = words + (!took.isEmpty() ? "; you took " + took : looked ? "" : "; you took nothing");
        if (Py.truthy(report.get("left"))) detail += "; still in " + (building ? "them" : "it") + ": " + report.get("left").replace("/", ", ");
        if (Py.truthy(report.get("locked")) && !result.equals("loot_locked")) detail += "; locked shut (no key, so you left them): " + report.get("locked").replace("/", ", ");
        // Too much to carry and nothing taken is a failure: as a success she tried the same pick-up again (2026-11-26).
        String end = result.equals("loot_full") && took.isEmpty() ? "failed" : LOOT_ENDS.get(result);
        status = new ModuleStatus(end, detail);
    }

    @Override
    public boolean wokenByPlayer() {
        if (!"woke".equals(result) || snap == null) return false;
        String why = Needs.fields(snap.selfCare, ",").getOrDefault("woke", "");
        return why.equals("player") || why.equals("shaken");
    }

    private void updateCare() {
        if (CARE_RUNNING.containsKey(result)) {
            status = new ModuleStatus("running", CARE_RUNNING.get(result));
            return;
        }
        String end = CARE_ENDS.get(result);
        if (end != null) {
            String words = end.equals("succeeded") ? Needs.careWords(snap != null ? snap.selfCare : "") : "";
            status = new ModuleStatus(end, !words.isEmpty() ? words : CARE_WORDS.getOrDefault(result, result));
        }
    }

    // Following him, he got into a vehicle she could not get into: one note per reason while it lasts.
    private String rideWhySeen = "";
    static final double SPAWN_ASK_EVERY_S = 5.0;
    private double spawnAskedAt = -1e9;

    private void noteRideWhy() {
        String why = snap.rideWhy;
        if (why.equals(rideWhySeen)) return;
        rideWhySeen = why;
        if (why.equals("no_seat")) note = "he got into a vehicle, but it has no free seat for you: you stay outside. Say so in a few words";
        else if (why.equals("locked")) note = "he got into a vehicle, but its free seats are behind locked doors: you stay outside unless he unlocks one. Say so in a few words";
        else if (why.equals("could_not_reach")) note = "you could not get to a door of his vehicle: you are still outside. Say so in a few words";
    }

    private static String forageWhy(String why) {
        return switch (why) {
            case "full" -> ", and stopped: you can carry no more";
            case "out" -> ", and stopped: the area is foraged out";
            case "time" -> ", and stopped after some hours of looking";
            default -> "";
        };
    }

    /**
     * How well what she made came out, from its condition (the game sets it by her skill): her own work, so she can
     * own it (2026-12-13: "Ah damn, I screwed it. Whatever."). Empty for things without a condition.
     */
    static String madeQuality(Map<String, String> r) {
        String cond = r.getOrDefault("cond", "");
        if (cond.isEmpty()) return "";
        int avg = Integer.parseInt(cond);
        int worst = Integer.parseInt(r.getOrDefault("worst", cond));
        if (avg >= 95) return "; it came out well made (" + avg + "% of full condition)";
        String how = avg < 60 ? "badly made: rough work, it came out at only " : "so-so work: it came out at ";
        return "; " + how + avg + "% of full condition" + (worst < avg - 10 ? " (the worst at " + worst + "%)" : "")
            + ", your own doing (your skill shows), and the materials are spent";
    }

    /** Home jobs (NpcJobs): how far along, and why one ended. */
    private void updateJob() {
        Map<String, String> r = Needs.fields(jobReport, ",");
        String what = r.getOrDefault("what", "");
        long made = r.get("made") == null || r.get("made").isEmpty() ? 0 : Long.parseLong(r.get("made"));
        long wanted = r.get("wanted") == null || r.get("wanted").isEmpty() ? 0 : Long.parseLong(r.get("wanted"));
        String missing = r.getOrDefault("missing", "");
        String done = craftAll ? "made " + made + " " + what : "made " + made + " of " + wanted + " " + what;
        // Which recipe her words found, when its name is not what it makes ("Rag", by "Rip Clothing").
        String by = r.getOrDefault("recipe", "").isEmpty() ? "" : " (by the recipe " + r.get("recipe") + ")";
        String returned = r.getOrDefault("returned", "");
        String took = r.getOrDefault("took", "").isEmpty() ? ""
            : " (you took " + r.get("took").replace("/", ", ") + " from the containers nearby"
                + (returned.isEmpty() ? "" : ", and put back " + returned.replace("/", ", ")) + ")";
        String fetching = r.getOrDefault("fetching", "");
        String returning = r.getOrDefault("returning", "");
        switch (result) {
            case "crafting" -> status = new ModuleStatus("running", !returning.isEmpty()
                ? (made > 0 ? done : "finished with " + what) + "; putting back " + returning.replace("/", ", ") + " where you found it"
                : !fetching.isEmpty()
                ? "fetching " + fetching.replace("/", ", ") + " from a container nearby, to make " + what + by
                : r.containsKey("opened") ? "nothing raw to cook: opening cans for the meal"
                : made > 0 ? done + " so far" : "making " + what + by + " now",
                wanted > 0 ? (double) made / wanted : 0.0);
            case "craft_done" -> status = new ModuleStatus("succeeded", r.containsKey("opened")
                ? "nothing raw to cook, so you opened " + made + " can" + (made == 1 ? "" : "s") + " for the meal (" + what + ")"
                : "you made " + made + " " + what + took + madeQuality(r));
            // Told to make all there is, running out is the end of it, not a failure.
            case "craft_short" -> status = craftAll
                ? (r.containsKey("stuck")
                    // more of it is there, but she could not go on (no room left in her bags, no way to it): her brain is told
                    ? new ModuleStatus("succeeded", "you made " + made + " " + what + took + madeQuality(r) + ", then had to stop with"
                        + " more left to do: you lack " + missing).partial(true)
                    : new ModuleStatus("succeeded", "you made " + made + " " + what + took + madeQuality(r) + ", and stopped when the "
                        + missing + " ran out (what you carry, what lies within reach and near where you stand)"))
                : new ModuleStatus("failed", done + took + madeQuality(r) + ", then ran out: you lack " + missing
                    + ", and the containers nearby do not hold it all");
            case "craft_missing" -> status = new ModuleStatus("failed", "you cannot make " + what + by + ": you lack " + missing
                + " (what you carry, what lies within reach and the containers nearby do not hold it all)");
            case "craft_unknown" -> status = new ModuleStatus("failed", "no recipe you can do by hand or on a table matches \"" + what + "\"");
            case "craft_unlearned" -> status = new ModuleStatus("failed", "you do not know how to make " + what + " yet: it has to be learned first (from a magazine or a book)");
            case "craft_skill" -> status = new ModuleStatus("failed", "making " + what + " needs " + r.getOrDefault("needs", "more skill") + ": you are not skilled enough yet");
            case "craft_bench" -> status = new ModuleStatus("failed", (made > 0 ? done + "; then " : "") + "making " + what
                + " needs a " + r.getOrDefault("bench", "workbench") + (r.containsKey("unreachable")
                ? ", and you could not get to the one nearby" : ", and there is none near you"));
            case "craft_surface" -> status = new ModuleStatus("failed", (made > 0 ? done + "; then " : "") + "it needs a table or counter to work on and you found none you could reach");
            case "job_interrupted" -> status = new ModuleStatus("failed", "you had to stop" + (made > 0 ? " after " + done
                : !r.getOrDefault("cooked", "").isEmpty() ? " after cooking " + r.get("cooked").replace("/", ", ")
                : !r.getOrDefault("left", "").isEmpty() ? ", leaving " + r.get("left").replace("/", ", ") + " cooking on the " + r.getOrDefault("at", "heat")
                : !r.getOrDefault("items", "").isEmpty() ? " after finding " + r.get("items").replace("/", ", ") : ""));
            case "cooking" -> status = new ModuleStatus("running", !r.getOrDefault("cooked", "").isEmpty()
                ? "cooked so far: " + r.get("cooked").replace("/", ", ") : "cooking " + r.getOrDefault("raw", "").replace("/", ", ")
                + " on the " + r.getOrDefault("at", "heat"));
            case "cook_left" -> status = new ModuleStatus("succeeded", "you put " + r.getOrDefault("left", "it").replace("/", ", ")
                + " on the " + r.getOrDefault("at", "heat") + " and left it cooking. It takes a while and burns if forgotten: a later cook step"
                + " (no params needed) goes back to it, waits if it is not done yet, takes it out and turns the heat off");
            case "cooked" -> status = new ModuleStatus("succeeded", "you cooked " + r.getOrDefault("cooked", "").replace("/", ", ")
                + " on the " + r.getOrDefault("at", "heat") + " and took it out");
            case "cook_nothing" -> status = new ModuleStatus("failed", r.containsKey("cans")
                ? "you only have canned food (" + r.get("cans") + "), and no can opener to open it"
                : r.containsKey("state") ? "the " + r.get("state") + ": nothing to cook"
                : "you carry nothing raw that can be cooked, and no pot or kettle of tainted water to boil" + (what.isEmpty() ? "" : " matching \"" + what + "\""));
            case "cook_no_power" -> status = new ModuleStatus("failed", "the stoves near you have no power, and there is no lit fire or barbecue");
            case "cook_unlit" -> status = new ModuleStatus("failed", "the only fire or barbecue near you is not lit, and you cannot light one yet");
            case "cook_no_heat" -> status = new ModuleStatus("failed", "there is no stove, barbecue or campfire within 20 tiles");
            case "cook_unreachable" -> status = new ModuleStatus("failed", "could not get to the " + r.getOrDefault("at", "stove"));
            case "cook_full" -> status = new ModuleStatus("failed", "the " + r.getOrDefault("at", "stove") + " is full");
            case "cook_cold" -> status = new ModuleStatus("failed", "the " + r.getOrDefault("at", "heat") + " went cold"
                + (!r.getOrDefault("left", "").isEmpty() ? "; still in it: " + r.get("left").replace("/", ", ") : ""));
            case "foraging" -> status = new ModuleStatus("running", "foraging: " + r.getOrDefault("found", "0") + " of "
                + r.getOrDefault("wanted", "?") + " found" + (!r.getOrDefault("items", "").isEmpty() ? " (" + r.get("items").replace("/", ", ") + ")" : ""));
            case "forage_done" -> status = new ModuleStatus("succeeded", "you found " + (!r.getOrDefault("items", "").isEmpty()
                ? r.get("items").replace("/", ", ") : "nothing") + forageWhy(r.getOrDefault("why", "")));
            case "forage_out" -> status = new ModuleStatus("failed", "this area is foraged out: nothing left to find here for now");
            case "forage_none" -> status = new ModuleStatus("failed", "you found nothing" + forageWhy(r.getOrDefault("why", "")));
            default -> { }
        }
    }

    // Building what the player marked with his build cursor (LLMNPC_Build.lua): "<seq>|<event>|<what>|<detail>|<left>|<held>".
    private long buildSeqAtStart = -1;

    static String[] buildParts(String report) {
        String[] p = (report == null ? "" : report).split("\\|", -1);
        String[] out = new String[6];
        for (int i = 0; i < 6; i++) out[i] = i < p.length ? p[i] : "";
        return out;
    }

    static long buildSeq(String report) {
        try {
            return Long.parseLong(buildParts(report)[0]);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Her brain's "build" step: running while she works through his list, then how it ended. */
    private void updateBuild() {
        String[] p = buildParts(snap.build);
        if (buildSeq(snap.build) <= buildSeqAtStart) return;   // nothing new since the step began
        String event = p[1], what = p[2], detail = p[3];
        boolean more = !p[4].isEmpty() && !p[4].equals("0");
        switch (event) {
            case "building" -> status = new ModuleStatus("running", "building the " + what + " he marked");
            case "done" -> status = more ? new ModuleStatus("running", "built the " + what + "; more to build")
                : new ModuleStatus("succeeded", "you built everything he marked (the " + what + " last)");
            case "failed" -> status = new ModuleStatus("failed", what.isEmpty() ? detail : "could not build the " + what + ": " + detail);
            case "stopped", "cancelled" -> status = new ModuleStatus("failed", "the building was stopped");
            default -> { }
        }
    }

    // A job of the game's own actions (LLMNPC_Work.lua): "<seq>|<event>|<kind>|<done>|<wanted>|<detail>".
    private long workSeqAtStart = -1;
    /** Jobs whose count is a number to reach (LLMNPC_Work: countIsTarget), not a most: ending under it is ending short. */
    static final Set<String> COUNT_IS_TARGET = Set.of("chop", "scrap", "lift");
    private boolean craftAll;      // the running craft was asked for "all"

    static final Map<String, String[]> WORK_WORDS = Map.ofEntries(
        Map.entry("barricade", new String[]{"boarding up", "boarded up", "window or door", "windows or doors"}),
        Map.entry("chop", new String[]{"chopping trees", "chopped down", "tree", "trees"}),
        Map.entry("scrap", new String[]{"taking furniture apart", "took apart", "piece of furniture", "pieces of furniture"}),
        Map.entry("lift", new String[]{"picking up a placed thing", "picked up", "placed thing", "placed things"}),
        Map.entry("fill", new String[]{"filling water", "filled", "container with water", "containers with water"}),
        Map.entry("read", new String[]{"reading", "read", "book", "books"}),
        Map.entry("fish", new String[]{"fishing", "caught", "catch", "catches"}),
        Map.entry("garden", new String[]{"tending the garden", "did", "garden job", "garden jobs"}),
        Map.entry("trap", new String[]{"trapping", "did", "trap job", "trap jobs"}),
        Map.entry("animals", new String[]{"seeing to the animals", "did", "animal job", "animal jobs"}),
        Map.entry("herd", new String[]{"herding", "moved", "animal", "animals"}),
        Map.entry("slaughter", new String[]{"slaughtering", "did", "animal", "animals"}),
        Map.entry("haul", new String[]{"hauling", "moved", "thing", "things"}),
        Map.entry("fuel", new String[]{"fuelling", "did", "gas can", "gas cans"}),
        Map.entry("drop", new String[]{"dropping things", "dropped", "thing", "things"}),
        Map.entry("generator", new String[]{"working on the generator", "did", "generator job", "generator jobs"}),
        Map.entry("lights", new String[]{"switching lights", "switched", "light", "lights"}),
        Map.entry("journal", new String[]{"writing in your journal", "wrote", "entry", "entries"}),
        Map.entry("repair", new String[]{"repairing", "repaired", "thing", "things"}),
        Map.entry("clean", new String[]{"cleaning", "cleaned", "square", "squares"}),
        Map.entry("unbarricade", new String[]{"taking boards down", "took down", "board", "boards"}),
        Map.entry("media", new String[]{"watching or listening", "did", "show", "shows"}));

    /** A hauling place for the bridge: an engine key, or "@x,y,z" for an anchor or the player (a spot). */
    static String placeOf(String key, Double x, Double y, Double z) {
        if (key == null || key.isEmpty() || key.equals("null")) return "";
        if ((key.startsWith("anchor:") || key.equals("player")) && x != null && y != null) {
            return "@" + (int) Math.floor(x) + "," + (int) Math.floor(y) + "," + (int) Math.floor(z == null ? 0 : z);
        }
        return key;
    }

    /** "@x,y,z" for a place, "" when there is none. */
    static String spotOf(Double x, Double y, Double z) {
        if (x == null || y == null) return "";
        return "@" + (int) Math.floor(x) + "," + (int) Math.floor(y) + "," + (int) Math.floor(z == null ? 0 : z);
    }

    static Double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : null;
    }

    private String choresSeen = "";

    /** Her chores at home (LLMNPC_Routine): "<n>|running|<what now>" or "<n>|failed|<why>". Never ends otherwise. */
    private void updateChores() {
        String r = snap.chores;
        if (r == null || r.isEmpty() || r.equals(choresSeen)) return;
        choresSeen = r;
        String[] p = r.split("\\|", 3);
        if (p.length < 3) return;
        if (p[1].equals("failed")) status = new ModuleStatus("failed", p[2]);
        else status = new ModuleStatus("running", p[2]);
    }

    private void updateWork() {
        if (buildSeq(snap.work) <= workSeqAtStart) return;   // nothing new since the step began
        String[] p = buildParts(snap.work);
        String event = p[1], kind = p[2], detail = p[5];
        long done = 0, wanted = 0;
        try {
            done = Long.parseLong(p[3]);
            wanted = Long.parseLong(p[4]);
        } catch (NumberFormatException ignored) {
            // an old report: counts unknown
        }
        String[] w = WORK_WORDS.getOrDefault(kind, new String[]{kind, kind, "one", "of them"});
        String noun = done == 1 ? w[2] : w[3];
        String sofar = w[1] + " " + done + " " + noun;
        switch (event) {
            case "working" -> status = new ModuleStatus("running", !detail.isEmpty() ? w[0] + ": " + detail
                : done > 0 ? w[0] + ": " + sofar + (wanted < 99 ? " of " + wanted : "") + " so far" : w[0] + " now",
                wanted > 0 && wanted < 99 ? (double) done / wanted : 0.0);
            case "done" -> status = new ModuleStatus("succeeded", (kind.equals("garden") || kind.equals("trap") || kind.equals("animals") || kind.equals("herd") || kind.equals("slaughter") || kind.equals("haul") || kind.equals("fuel") || kind.equals("drop") || kind.equals("generator") || kind.equals("lights") || kind.equals("journal") || kind.equals("repair") || kind.equals("clean") || kind.equals("unbarricade") || kind.equals("media")) && !detail.isEmpty() ? "you " + detail
                : "you " + sofar + (detail.isEmpty() ? "" : " (" + detail + ")"))
                .partial(COUNT_IS_TARGET.contains(kind) && wanted > 0 && wanted < 99 && done < wanted);
            case "failed" -> status = new ModuleStatus("failed", (done > 0 ? "you " + sofar + ", then stopped: " : "you could not: ") + detail);
            case "stopped" -> status = new ModuleStatus("failed", "you stopped" + (done > 0 ? " after you " + sofar : ""));
            default -> { }
        }
    }

    // A blocked walk (no way through yet; the body keeps trying, less and less often): one note for
    // the brain per destination, again after BLOCKED_NOTE_S if it is still blocked.
    static final double BLOCKED_NOTE_S = 120.0;
    private String note;
    private String blockedGoal = "";
    private double blockedNoteAt = -1e9;

    /** A walk waiting for a way through (the body retries by itself): only the player changes it. */
    public boolean walkBlocked() {
        return ("blocked".equals(result) || "window".equals(result)) && call != null && WALK_MODULES.contains(call.module);
    }

    @Override
    public String takeNote() {
        String n = note;
        note = null;
        return n;
    }

    private void updateWalk() {
        if (result.equals("window")) {
            status = new ModuleStatus("running", "the doors are shut: you are getting in through a window");
            return;
        }
        if (result.equals("blocked")) {
            double now = clock.getAsDouble();
            String goal = Py.f0(walkGoal[0]) + "," + Py.f0(walkGoal[1]);
            if (!goal.equals(blockedGoal) || now - blockedNoteAt >= BLOCKED_NOTE_S) {
                blockedGoal = goal;
                blockedNoteAt = now;
                // Named by her handle, as every other event is, not by the engine's key (2026-12-28).
                String named = call.handle != null ? call.handle : null;
                note = call.module + (named != null ? "(" + named + ")" : "") + ": no way through yet (something shut or"
                    + " in the way); you keep trying by yourself, less often as time goes on, and go as soon as the way opens. Say so in a few words; your step goes on"
                    + (snap != null && snap.crowbar ? ". You carry a crowbar: you may offer to pry a locked door or window open (loud);"
                    + " do it only if he agrees" : "");
            }
            status = new ModuleStatus("running", "no way through yet; trying again now and then");
            return;
        }
        ModuleStatus f = finished(result);
        if (f != null) {
            status = f;
        } else {
            double left = Math.hypot(walkGoal[0] - snap.x, walkGoal[1] - snap.y);
            status = new ModuleStatus("running", "", Math.max(0.0, 1 - left / Math.max(walkDistance, 1.0)));
        }
    }

    /** Heavy work she does not do while weak after being down, until a rest in a bed (2026-11-20). */
    static final Set<String> HEAVY_MODULES = Set.of("craft", "build", "barricade", "chop_trees", "scrap_furniture", "garden");

    @Override
    @SuppressWarnings("unchecked")
    public void start(ModuleCall c) {
        call = c;
        status = new ModuleStatus("running");
        if (snap != null && snap.weak && HEAVY_MODULES.contains(c.module)) {
            status = new ModuleStatus("failed", "you are too weak for heavy work since you were knocked out: "
                + "not until you have rested in a bed");
            return;
        }
        followMark = null;
        followRetried = false;
        wayIn = 0;
        List<String> ruleList = new ArrayList<>();
        if (c.params.get("rules") instanceof List<?> l) for (Object r : l) ruleList.add(String.valueOf(r));
        String rules = String.join(",", ruleList);
        if (!rules.equals(rulesSent)) {
            send(Py.rstrip("rules " + rules, " \t"));
            rulesSent = rules;
        }
        switch (c.module) {
            case "follow" -> callToken = send("follow");
            case "wait" -> callToken = send("stop");
            case "rest" -> callToken = send("rest");
            case "fight" -> callToken = send(c.params.get("at") instanceof String at ? "fight " + at : "fight");
            case "flee" -> callToken = send("flee");
            case "heal" -> callToken = send(Handles.PLAYER_KEY.equals(c.key) ? "heal player" : "heal self");
            case "loot_container" -> {
                List<String> tags = new ArrayList<>();
                if (c.params.get("priority_tags") instanceof List<?> l) {
                    for (Object t : l) tags.add(Py.strip(String.valueOf(t)).replace(" ", "_").replace(",", ""));
                }
                // How many, when he wants only some ("grab two cans of beans", 2026-11-28).
                if (c.params.get("count") instanceof Number n) tags.add("count:" + n.intValue());
                if (c.key != null && c.key.startsWith("i")) tags.add("inside:1");   // a bag lying there: searched, not picked up
                lootCommand = Py.rstrip("loot " + c.key + " " + String.join(",", tags), " \t");
                callToken = send(lootCommand);
            }
            case "eat", "drink", "equip" -> {
                String item = String.valueOf(c.params.getOrDefault("item", ""));
                callToken = send(!item.isEmpty() ? c.module + " " + toHex(item) : c.module);
            }
            case "give", "take" -> {   // one kind or several ("a,b"), and how many of each
                String item = String.valueOf(c.params.getOrDefault("item", ""));
                int each = c.params.get("count") instanceof Number n ? n.intValue() : 1;
                callToken = send(!item.isEmpty() ? c.module + " " + toHex(item) + (each > 1 ? " " + each : "") : c.module);
            }
            case "sleep" -> callToken = send("sleep");
            case "wash" -> callToken = send("wash");
            case "force_open" -> callToken = send("force " + c.key);
            case "get_in" -> callToken = send("board " + c.key);
            case "get_out" -> callToken = send("unboard");
            case "cook" -> {
                String item = String.valueOf(c.params.getOrDefault("item", ""));
                boolean leave = Py.truthy(c.params.get("leave"));
                callToken = send((leave ? "cookleave" : "cook") + (!item.isEmpty() ? " " + toHex(item) : ""));
            }
            case "forage" -> callToken = send("forage " + (int) Py.toDouble(c.params.getOrDefault("count", 10)) + " "
                + (int) Py.toDouble(c.params.getOrDefault("tiles", 15)));
            case "craft" -> {
                craftAll = "all".equals(c.params.get("count"));     // until the materials run out (the body's most is 50)
                callToken = send("craft " + toHex(String.valueOf(c.params.getOrDefault("recipe", ""))) + " "
                    + (craftAll ? 50 : (int) Py.toDouble(c.params.getOrDefault("count", 1))));
            }
            case "build" -> {
                buildSeqAtStart = buildSeq(snap == null ? "" : snap.build);
                callToken = send("build");
            }
            case "barricade", "chop_trees", "scrap_furniture", "take_furniture", "fill_water", "read", "fish", "garden", "trap", "tend_animals", "herd_animals", "slaughter_animals", "haul", "fuel", "drop", "generator", "lights", "journal", "repair", "clean", "unbarricade", "media" -> {
                workSeqAtStart = buildSeq(snap == null ? "" : snap.work);
                String arg = switch (c.module) {
                    case "barricade" -> c.key == null ? "" : c.key;
                    case "scrap_furniture", "take_furniture" -> c.key == null ? "" : c.key + "@" + (int) Math.floor(c.z != null ? c.z : snap != null ? snap.z : 0);
                    case "read" -> String.valueOf(c.params.getOrDefault("item", ""));
                    case "garden" -> c.params.getOrDefault("task", "all") + ":" + c.params.getOrDefault("seed", "");
                    case "trap" -> c.params.getOrDefault("task", "all") + (Boolean.TRUE.equals(c.params.get("alive")) ? ":alive" : "");
                    case "tend_animals" -> c.params.getOrDefault("task", "all") + ":" + c.params.getOrDefault("which", "");
                    case "herd_animals" -> c.params.getOrDefault("task", "lead") + ":" + c.params.getOrDefault("which", "");
                    case "slaughter_animals" -> c.params.getOrDefault("task", "all") + ":" + c.params.getOrDefault("which", "");
                    // what|from|to: a key, or @x,y,z for a place (an anchor), "" for the floor around her, "me" for what she carries
                    case "haul" -> c.params.getOrDefault("what", "") + "|" + (c.params.containsKey("mine") ? "me" : placeOf(c.key, c.x, c.y, c.z)) + "|"
                        + placeOf(String.valueOf(c.params.getOrDefault("to_key", "")), num(c.params.get("to_x")), num(c.params.get("to_y")), num(c.params.get("to_z")));
                    // task|key: the vehicle, gas pump or generator ("" for the nearest pump)
                    case "fuel" -> c.params.getOrDefault("task", "fill") + "|" + (c.key == null || c.key.equals("null") ? "" : c.key);
                    case "drop" -> String.valueOf(c.params.getOrDefault("item", ""));
                    case "journal" -> String.valueOf(c.params.getOrDefault("text", ""));
                    case "repair" -> String.valueOf(c.params.getOrDefault("item", ""));
                    case "unbarricade" -> "building|" + (c.key == null || c.key.equals("null") ? "" : c.key);
                    // task|where|building key ("" for where she is)
                    case "clean" -> c.params.getOrDefault("task", "blood") + "|" + c.params.getOrDefault("where", "building") + "|"
                        + (c.key == null || c.key.equals("null") ? "" : c.key);
                    // task|where|building key ("" for the one she is in)
                    case "lights" -> c.params.getOrDefault("task", "off") + "|" + c.params.getOrDefault("where", "building") + "|"
                        + (c.key == null || c.key.equals("null") ? "" : c.key);
                    // task|key|to: the generator ("" for the nearest), and where to move it (@x,y,z)
                    case "generator" -> c.params.getOrDefault("task", "on") + "|" + (c.key == null || c.key.equals("null") ? "" : c.key) + "|"
                        + spotOf(num(c.params.get("to_x")), num(c.params.get("to_y")), num(c.params.get("to_z")));
                    // device|channel|minutes: tv or radio, a word from the channel name ("" for its own), game minutes
                    case "media" -> c.params.getOrDefault("device", "tv") + "|" + c.params.getOrDefault("channel", "") + "|"
                        + (int) Py.toDouble(c.params.getOrDefault("minutes", 60));
                    default -> "";
                };
                int count = (int) Py.toDouble(c.params.getOrDefault("count", c.module.equals("fuel") ? 20 : c.module.equals("drop") || c.module.equals("garden") ? 50 : c.module.equals("repair") ? 20 : c.module.equals("clean") || c.module.equals("unbarricade") ? 50 : 1));
                int extra = (int) Py.toDouble(c.params.getOrDefault(c.module.equals("barricade") ? "planks" : "tiles", 0));
                callToken = send("work " + WORK_KINDS.get(c.module) + " " + (arg.isEmpty() ? "-" : toHex(arg)) + " " + count
                    + (extra > 0 ? " " + extra : ""));
            }
            case "pick_up" -> callToken = send("loot " + c.key + (c.params.get("count") instanceof Number n ? " count:" + n.intValue() : ""));
            case "move_to" -> walkToTarget(c);
            case "overlook" -> {
                // The body picks the spot; how far along she is, is measured to what she watches.
                walkGoal = new double[]{c.x, c.y};
                walkDistance = Math.hypot(c.x - snap.x, c.y - snap.y);
                callToken = send("overlook " + Py.f(c.x, 2) + " " + Py.f(c.y, 2) + " " + Py.f0(c.z == null ? snap.z : c.z));
            }
            case "chores" -> {
                if (Brain.home == null) {
                    status = new ModuleStatus("failed", "there is no HOME yet: he has to show you where home is first");
                } else if (snap == null || !Brain.atHome(snap.x, snap.y, snap.z)) {
                    status = new ModuleStatus("failed", "you are not at HOME: move_to HOME first, then your chores");
                } else {
                    choresSeen = "";
                    callToken = send("chores " + toHex(c.params.getOrDefault("job", "animals") + "|"
                        + c.params.getOrDefault("task", "all") + ":" + c.params.getOrDefault("which", "")));
                    status = new ModuleStatus("running", "at home with your chores");
                }
            }
            case "move_dir" -> {
                String dir = (String) c.params.get("direction");
                if (dir.equals("up") || dir.equals("down")) {
                    walkGoal = new double[]{snap.x, snap.y};
                    walkDistance = 1.0;
                    callToken = send("floor " + dir);
                    return;
                }
                double[] d = Contract.DIRECTIONS.get(dir);
                double scale = Py.toDouble(c.params.get("tiles")) / Math.hypot(d[0], d[1]);
                walk(snap.x + d[0] * scale, snap.y + d[1] * scale, snap.z);
            }
            default -> status = new ModuleStatus("failed", "no module " + c.module);
        }
    }

    /** On a move_to call: its target is a window, so she stands at it on her side of the wall. */
    static final String AT_WINDOW = "at_window";

    private void walkToTarget(ModuleCall c) {
        double gap = Math.hypot(c.x - snap.x, c.y - snap.y);
        if (Boolean.TRUE.equals(c.params.get(AT_WINDOW))) {
            walkGoal = new double[]{c.x, c.y};
            walkDistance = gap;
            callToken = send("walk " + Py.f(c.x, 2) + " " + Py.f(c.y, 2) + " " + Py.f0(c.z == null ? snap.z : c.z) + " window");
        } else if (!Handles.PLAYER_KEY.equals(c.key)) {
            walk(c.x, c.y, c.z);
        } else if (gap <= PERSON_GAP_TILES) {
            status = new ModuleStatus("succeeded", "already there");
        } else {
            double keep = (gap - PERSON_GAP_TILES) / gap;
            walk(snap.x + (c.x - snap.x) * keep, snap.y + (c.y - snap.y) * keep, c.z);
        }
    }

    private void walk(double x, double y, Double z) {
        double zz = z == null ? snap.z : z;
        walkGoal = new double[]{x, y};
        walkDistance = Math.hypot(x - snap.x, y - snap.y);
        callToken = send("walk " + Py.f(x, 2) + " " + Py.f(y, 2) + " " + Py.f0(zz));
    }

    @Override
    public ModuleStatus moduleStatus() {
        return status;
    }

    @Override
    public List<Chat> pollChat() {
        List<Chat> messages = new ArrayList<>();
        List<String> raw = transport.readChat();
        if (raw == null) {
            chatPrimed = true;
            return messages;
        }
        List<List<String>> entries = new ArrayList<>();
        for (String line : raw) {
            List<String> parts = Py.split(line);
            if ((parts.size() == 2 || parts.size() == 3) && !parts.get(0).isEmpty() && parts.get(0).chars().allMatch(Character::isDigit)) {
                entries.add(parts);
            }
        }
        if (!chatPrimed) {
            chatPrimed = true;
            long max = 0;
            for (List<String> p : entries) max = Math.max(max, Long.parseLong(p.get(0)));
            chatSeen = max;
            return messages;
        }
        if (!entries.isEmpty() && Long.parseLong(entries.get(entries.size() - 1).get(0)) < chatSeen) chatSeen = 0;
        for (List<String> p : entries) {
            long number = Long.parseLong(p.get(0));
            if (number > chatSeen) {
                chatSeen = number;
                try {
                    Map<String, Object> pointed = p.size() == 3 ? parsePointing(fromHex(p.get(2))) : null;
                    messages.add(new Chat("Player", fromHex(p.get(1)), pointed));
                } catch (IllegalArgumentException e) {
                    Log.warn("body", "bad chat line: " + Py.repr(p.get(0)));
                }
            }
        }
        return messages;
    }

    public void prioritize(double seconds, boolean insist) {
        send("priority " + Py.f0(seconds) + " " + (insist ? 1 : 0));
    }

    /** He told her to come away from the fight (or asked her to fight again): see NpcBody.setHoldBack. */
    public void holdBack(boolean on) {
        send("holdback " + (on ? 1 : 0));
    }

    @Override
    public void say(String text) {
        send("say " + toHex(text));
    }

    @Override
    public void markMap(double x, double y, String label) {
        send("mark " + (int) Math.floor(x) + " " + (int) Math.floor(y) + " " + toHex(label));
    }

    @Override
    public void bubble(String text) {
        send("bubble " + toHex(text));
    }

    @Override
    public void face(String name) {
        if (name != null && !name.isEmpty()) send("face " + name);
    }

    @Override
    public void gesture(String name) {
        if (name != null && !name.isEmpty()) send("emote " + name);
    }

    @Override
    public void shout() {
        send("shout");
    }

    @Override
    public void join() {
        send("join");
    }

    @Override
    public void setRoutine(String line) {
        send("routine " + toHex(line));
    }

    @Override
    public void felt(String kind) {
        if (kind != null && !kind.isEmpty()) send("felt " + kind);
    }

    @Override
    public void close() {
        transport.clear();
    }
}
