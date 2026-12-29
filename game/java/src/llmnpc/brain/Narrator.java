package llmnpc.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Contract.ModuleSpec;
import llmnpc.brain.Handles.Known;
import llmnpc.brain.gen.TxtNarrator;

/**
 * Turns filtered observations into the compact text the LLM reads (interpreter/narrator.py).
 * The system prompt never changes; the briefing is rebuilt now and then; the update carries changes.
 */
public final class Narrator {
    public static final int MAX_DIFF_LINES = 6;
    public static final int MAX_CALLS_PER_BRIEFING = 20;
    public static final int CLOSE_BY_LIMIT = 8;
    public static final int OBJECTS_LIMIT = 8;
    public static final int PLANTS_LIMIT = 3;
    static final java.util.Set<String> PLANT_LABELS = java.util.Set.of("tree", "bush", "tree stump", "plant", "shrub", "hedge", "grass", "flowers");

    static boolean isPlant(Known item) {
        return PLANT_LABELS.contains(item.label);
    }
    public static final int BUILDINGS_LIMIT = 4;
    public static final List<String> NOT_SENSED = Contract.stringList(TxtNarrator.NOT_SENSED);

    /** Who the NPC is: same loop, different persona and wording (brain/profiles.py). */
    public static final class Profile {
        public final String id, label, persona, troubleLine;
        public final List<String> traits;

        public Profile(String id, String label, String persona, String troubleLine, List<String> traits) {
            this.id = id;
            this.label = label;
            this.persona = persona;
            this.troubleLine = troubleLine;
            this.traits = traits;
        }

        public static Profile load(String id) {
            List<?> row = (List<?>) ((Map<?, ?>) TxtNarrator.PROFILES).get(id);
            if (row == null) row = (List<?>) ((Map<?, ?>) TxtNarrator.PROFILES).get("immersion");
            return new Profile(id, (String) row.get(0), (String) row.get(1), (String) row.get(2),
                Contract.stringList(row.get(3)));
        }
    }

    /**
     * How she feels about the player, from the game's affinity level 0-10 (2026-11-12): it shifts her
     * tone and how warmly she speaks up; she never refuses orders because of it.
     */
    static String bondWords(int level, String bond) {
        if (level < 0) return "";
        if ("love".equals(bond) && level >= 7) return "you are in love with him, and he knows it";
        if (level <= 1) return "you are wary of him: clipped, cold, quick to snap, and you keep your distance";
        if (level <= 4) return "you are getting used to him: dry jokes, a little teasing, still guarded about yourself";
        if (level <= 6) return "you are close to him and look out for him: you tease him and let some warmth show";
        if (level <= 9) return "he is one of the people who matter most to you";
        return "he is family to you; you would do anything for him";
    }

    /** What she will not do for him yet, by affinity, so she says no instead of yes-then-no (2026-11-14). */
    static String trustWords(String trust) {
        boolean give = trust.contains("give"), wear = trust.contains("wear");
        // Her journal (2026-11-26): private until she is very close to him.
        String journal = trust.contains("journal") ? "" : "; your journal is private: you do not let him read it or hand it to him yet";
        if (give && wear) return journal.isEmpty() ? "" : journal.substring(2);
        // Only her keepsakes (2026-12-20: supplies are shared, ordinary things are never refused).
        if (!give) return "you do not know him well enough yet to part with a keepsake of yours (what is marked (keepsake), or"
            + " what you hold dear) or to dress as he asks: say no to those; anything else you carry you hand over when he asks" + journal;
        return "you do not know him well enough yet to dress as he asks: say no to that" + journal;
    }

    public static String systemPrompt(String name, Profile profile, Set<String> modules, boolean interrupts, Set<String> rules) {
        List<String> stepParts = new ArrayList<>();
        for (ModuleSpec spec : Contract.MODULES.values()) if (modules.contains(spec.name)) stepParts.add(spec.prompt);
        String steps = String.join("\n", stepParts);
        List<String> examples = new ArrayList<>();
        for (Object row : TxtNarrator.EXAMPLES) {
            List<?> r = (List<?>) row;
            if (modules.contains((String) r.get(0))) examples.add((String) r.get(1));
        }
        Map<String, String> values = new LinkedHashMap<>();
        values.put("steps", Py.format(steps));
        values.put("examples", String.join("\n", examples));
        values.put("not_sensed", String.join("; ", NOT_SENSED));
        values.put("faces", String.join(", ", Contract.facesAllowed(true)));
        values.put("interrupts", interrupts ? Py.format(TxtNarrator.INTERRUPT_RULE) : "");
        String text = Py.format(TxtNarrator.RULES, values);
        List<String> known = new ArrayList<>();
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtNarrator.MISSION_RULE_HELP).entrySet()) {
            if (rules.contains((String) e.getKey())) known.add((String) e.getValue());
        }
        String missionRules = "";
        if (!known.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (String line : known) parts.add("  " + line);
            missionRules = "- Rules, only these:\n" + String.join("\n", parts) + "\n";
        }
        List<String> missionExamples = new ArrayList<>();
        for (Object row : TxtNarrator.MISSION_EXAMPLES) {
            List<?> r = (List<?>) row;
            List<String> needs = Contract.stringList(r.get(0));
            String example = (String) r.get(1);
            if (modules.containsAll(needs) && (!example.contains("rules") || !known.isEmpty())) missionExamples.add(example);
        }
        Map<String, String> mission = new LinkedHashMap<>();
        mission.put("max_phases", String.valueOf(Contract.MAX_PHASES));
        mission.put("conditions", Conditions.promptLines());
        mission.put("mission_rules", missionRules);
        mission.put("mission_examples", String.join("\n", missionExamples));
        text += Py.format(TxtNarrator.MISSIONS, mission);
        Map<String, String> who = new LinkedHashMap<>();
        who.put("name", name);
        return Py.format(profile.persona, who) + "\n\n" + SHARED_SUPPLIES + "\n\n" + text;
    }

    /** 2026-12-20: no thing is his or hers; where it sits is only about weight. */
    static final String SHARED_SUPPLIES = "You and the player share your supplies: who carries what is only about weight, and nothing you"
        + " carry is \"his\" or \"yours\". Use what you carry when you need it (a bandage when you bleed, food when you are hungry),"
        + " hand over what he asks for, and tell him when you use up the last of something scarce (the last bandage, the last food,"
        + " the last rounds). A gift is different only in what it means to you, never in who may use it.";

    static final String[] COMPASS_NAMES = {"north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest"};

    /** Compass word for a world offset. In the game, +x is east and +y is south. */
    public static String compass(double dx, double dy) {
        double angle = Ranking.pymod(Math.toDegrees(Math.atan2(dx, -dy)), 360);
        return COMPASS_NAMES[(int) (Math.floor((angle + 22.5) / 45)) % 8];
    }

    public static String gameClock(Double hours) {
        if (hours == null) return "unknown";
        long h = (long) (double) hours;   // int() truncates toward zero
        return String.format("%02d:%02d", Math.floorMod(h, 24), (long) (Ranking.pymod(hours, 1) * 60));
    }

    /** What she can and cannot do with a door or window, said where it is listed, so she never offers a
     * way in her steps do not have ("I'll try the window", then stood at it; 2026-11-14). */
    static String canDo(Known item) {
        if (!item.kind.equals("D")) return "";
        if (item.label.equals("window")) {
            if (item.state.contains("boarded")) return " (boarded up: no way through for you)";
            if (item.state.contains("fixed shut")) return " (fixed shut: it cannot be opened, and no crowbar pries it)";
            if (item.state.contains("locked")) return " (locked: from outside only a crowbar would open it)";
            if (item.state.contains("broken")) return " (glass still in the frame: it would cut you)";
            return " (to climb in, move_to the building: you pick a window that opens)";
        }
        if (item.state.contains("boarded")) return " (boarded up: no way through for you)";
        if (item.state.contains("locked")) return " (locked: from outside only a crowbar would open it)";
        return "";
    }

    public static String where(double x, double y, double toX, double toY) {
        double gap = Perception.distance(x, y, toX, toY);
        if (gap < 1) return "right next to you";
        return Py.f0(gap) + " " + (Py.round(gap) == 1 ? "tile" : "tiles") + " " + compass(toX - x, toY - y);
    }

    public static String factLine(Known item) {
        String text = item.handle + " " + item.label;
        if (!item.state.isEmpty()) text += ", " + item.state;
        if (!item.actions.isEmpty()) text += " [" + String.join(", ", item.actions) + "]";
        return text;
    }

    public static String threatLine(Known group, Snapshot snap) {
        String noun = group.count == 1 ? "zombie" : "zombies";
        String span = group.farthest - group.nearest < 1 ? Py.f0(group.nearest) + " tiles"
            : Py.f0(group.nearest) + " to " + Py.f0(group.farthest) + " tiles";
        String trend = group.closing ? ", closing" : "";
        return group.handle + " " + group.count + " " + noun + ", " + compass(group.x - snap.x, group.y - snap.y) + ", "
            + span + trend;
    }

    public static String selfLine(Snapshot snap) {
        List<String> bits = new ArrayList<>();
        bits.add("health " + Py.f0(Math.min(snap.health, 1.0) * 100) + "/100");
        if (!snap.feeling.isEmpty()) bits.add("feeling " + snap.feeling);
        if (snap.bleeding) bits.add("bleeding");
        if (!snap.wounds.isEmpty()) bits.add("wounds: " + String.join(", ", snap.wounds));
        if (snap.bandages != 0) bits.add(snap.bandages + " bandages");
        if (!snap.holding.isEmpty()) bits.add("holding " + snap.holding);
        if (!snap.leading.isEmpty()) bits.add("leading on a rope: " + snap.leading.replace("/", ", "));
        if (!snap.pack.isEmpty()) bits.add("carrying " + snap.pack);
        if (!snap.wearing.isEmpty()) bits.add("wearing " + snap.wearing);
        if (!snap.recruited) bits.add(startWords(snap.phase));
        if (snap.riding.equals("seated")) bits.add("riding in his vehicle as a passenger (you get out when he does; from in here you fight nothing: say what you see)");
        else if (snap.riding.equals("waiting")) bits.add("sitting in a vehicle as a passenger; you stay in it until he tells you to get out or to come");
        else if (snap.riding.equals("walking") || snap.riding.equals("entering")) bits.add("getting into a vehicle");
        else if (snap.riding.equals("exiting")) bits.add("getting out of the vehicle");
        String[] build = NativeBody.buildParts(snap.build);
        int buildLeft = build[4].matches("[0-9]+") ? Integer.parseInt(build[4]) : 0;
        if (build[1].equals("building")) {
            bits.add("building a " + build[2] + " where the player marked it with his build cursor"
                + (buildLeft > 0 ? ", then " + buildLeft + " more he marked" : "") + " (his order: you keep at it unless he says otherwise)");
        } else if (buildLeft > 0 && build[5].equals("1")) {
            bits.add(buildLeft + " thing" + (buildLeft != 1 ? "s" : "") + " the player marked for you to build still waiting (the build step takes them up again)");
        }
        if (snap.weak) bits.add("weak and unsteady since you were knocked out: a few hours' rest in a bed would bring your strength back, but you ask the player first and go only if he agrees. Until then no heavy work: crafting, building, "
            + "barricading, chopping trees, taking things apart and gardening you turn down (say why: you are too weak until "
            + "you have rested). You can still fight, and do light things: cooking, foraging, fishing, reading, fetching, "
            + "filling water");
        if (snap.dirt >= 0.5) bits.add("filthy, blood and dirt all over you");
        else if (snap.dirt >= 0.2) bits.add("dirty");
        String busy = switch (snap.reflex) {
            case "defending" -> "defending yourself";
            case "retreating" -> "backing off from a crowd, fighting";
            case "fleeing" -> "running for your life";
            case "bandaging" -> "bandaging yourself";
            default -> null;
        };
        bits.add(busy != null ? busy : snap.fighting ? "fighting" : "not fighting");
        if (snap.asleep) bits.add("asleep");
        if (snap.holdBack) bits.add("holding back: he wants you with him, not fighting, so you only hit one that is right on you; plan fight only if he asks you to fight");
        if (snap.stance.equals("passive")) bits.add("fight setting passive: while you follow him you take on only zombies that are on you or on him, unless told to fight; holding a place you defend it");
        else if (snap.stance.equals("aggressive")) bits.add("fight setting aggressive: you go after any zombie you see within 15 tiles, and patrol where you are told to stay");
        if (!snap.facing.isEmpty()) bits.add("facing " + snap.facing);
        String bond = bondWords(snap.affinity, snap.bond);
        if (!bond.isEmpty()) bits.add(bond);
        String trust = trustWords(snap.trust);
        if (!trust.isEmpty()) bits.add(trust);
        return "You: " + String.join(", ", bits) + ".";
    }

    public final String profileLabel;
    public String briefing = "";
    public Map<String, String> briefed = new LinkedHashMap<>();
    public int calls = 0;

    public Narrator(String profileLabel) {
        this.profileLabel = profileLabel;
    }

    private void rebuild(List<Known> things, String memory) {
        List<Known> kept = new ArrayList<>();
        for (Known k : things) if (!k.kind.equals("O")) kept.add(k);
        List<String> lines = new ArrayList<>();
        lines.add("[profile: " + profileLabel + "]");
        if (!kept.isEmpty()) {
            lines.add("Known around here:");
            for (Known k : kept) lines.add("  " + factLine(k));
        }
        briefing = String.join("\n", lines);
        briefed = new LinkedHashMap<>();
        for (Known k : kept) briefed.put(k.handle, factLine(k));
        calls = 0;
    }

    private List<String> diff(List<Known> things) {
        Map<String, String> now = new LinkedHashMap<>();
        for (Known k : things) if (!k.kind.equals("O")) now.put(k.handle, factLine(k));
        List<String> lines = new ArrayList<>();
        for (String h : briefed.keySet()) if (!now.containsKey(h)) lines.add("  gone: " + h);
        for (Map.Entry<String, String> e : now.entrySet()) if (!briefed.containsKey(e.getKey())) lines.add("  new: " + e.getValue());
        for (Map.Entry<String, String> e : now.entrySet()) {
            if (briefed.containsKey(e.getKey()) && !briefed.get(e.getKey()).equals(e.getValue())) lines.add("  now: " + e.getValue());
        }
        return lines;
    }

    public String render(Snapshot snap, String playerName, List<Known> things, List<Known> groups, String currentStep,
                         List<String> events, List<String> conversation, List<String> reference, String memory,
                         double playerSeenAgo, String playerSeenDir, String anchors) {
        List<String> diff = diff(things);
        if (briefing.isEmpty() || diff.size() > MAX_DIFF_LINES || calls >= MAX_CALLS_PER_BRIEFING) {
            rebuild(things, memory);
            diff = new ArrayList<>();
        }
        calls++;
        List<String> lines = new ArrayList<>();
        lines.add("Now:");
        lines.add(timeLine(snap));
        String routine = routineLine(snap.routine);
        if (!routine.isEmpty()) lines.add(routine);
        Lore lore = Lore.active;
        String news = lore != null ? lore.newsBy(snap.date) : "";
        if (!news.isEmpty()) lines.add(news);
        lines.add(selfLine(snap));
        if (!snap.place.isEmpty()) lines.add("You are in: " + snap.place + ".");
        String town = lore != null ? lore.townOf(snap.x, snap.y) : "";
        if (!town.isEmpty()) lines.add("Town: " + town + ".");
        // Where things are, for sure (Places): what she knows round here, or that she does not know this town.
        Places places = Places.active;
        String known = places != null ? places.around(snap.x, snap.y) : "";
        if (!known.isEmpty()) lines.add(known);
        lines.add(playerLine(snap, playerName, playerSeenAgo, playerSeenDir));
        if (anchors != null && !anchors.isEmpty()) lines.add(anchors);
        lines.addAll(threatLines(snap, groups));
        Comparator<Known> nearest = Comparator.comparingDouble(k -> Perception.distance(snap.x, snap.y, k.x, k.y));
        List<Known> buildings = new ArrayList<>();
        List<Known> close = new ArrayList<>();
        List<Known> around = new ArrayList<>();
        for (Known k : things) {
            if (!k.inView) continue;
            if (k.kind.equals("B")) buildings.add(k);
            else if (k.kind.equals("O")) around.add(k);
            else close.add(k);
        }
        buildings.sort(nearest);
        close.sort(nearest);
        around.sort(nearest);
        if (!buildings.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Known item : buildings.subList(0, Math.min(BUILDINGS_LIMIT, buildings.size()))) {
                if (item.state.contains("you are inside")) parts.add(item.handle + " " + item.label + " (" + item.state + ")");
                else parts.add(item.handle + " " + item.label + ", " + where(snap.x, snap.y, item.x, item.y)
                    + (!item.state.isEmpty() ? " (" + item.state + ")" : ""));
            }
            lines.add("Buildings: " + String.join("; ", parts));
        }
        if (!close.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Known item : close.subList(0, Math.min(CLOSE_BY_LIMIT, close.size()))) {
                parts.add(item.handle + " " + item.label + looks(item) + (!item.state.isEmpty() ? ", " + item.state : "") + ", "
                    + where(snap.x, snap.y, item.x, item.y) + canDo(item));
            }
            lines.add("Close by: " + String.join("; ", parts));
        }
        if (!around.isEmpty()) {
            // What stands out first: trees and bushes only after everything else, at most a few named,
            // the rest one line. In the woods the nearest eight were all bushes (2026-11-14).
            List<Known> standOut = new ArrayList<>(), plants = new ArrayList<>();
            for (Known item : around) (isPlant(item) ? plants : standOut).add(item);
            List<Known> shown = new ArrayList<>(standOut.subList(0, Math.min(OBJECTS_LIMIT, standOut.size())));
            int plantsShown = Math.min(Math.min(PLANTS_LIMIT, plants.size()), OBJECTS_LIMIT - shown.size());
            shown.addAll(plants.subList(0, Math.max(0, plantsShown)));
            List<String> parts = new ArrayList<>();
            for (Known item : shown) {
                parts.add(item.handle + " " + item.label + count(item) + (!item.state.isEmpty() ? ", " + item.state : "") + ", " + where(snap.x, snap.y, item.x, item.y)
                    + (item.actions.contains("loot_container") ? " [loot_container]" : ""));
            }
            if (plants.size() > Math.max(0, plantsShown)) parts.add("trees and bushes all around");
            lines.add("Around you: " + String.join("; ", parts));
        }
        if (!diff.isEmpty()) {
            lines.add("Changed since your briefing:");
            lines.addAll(diff);
        }
        lines.add("Current step: " + currentStep + ".");
        if (memory != null && !memory.isEmpty()) lines.addAll(splitlines(memory));
        if (!conversation.isEmpty()) {
            lines.add("Recent conversation:");
            for (String c : conversation) lines.add("  " + c);
        }
        if (!events.isEmpty()) {
            lines.add("Since last update:");
            for (String e : events) lines.add("  " + e);
        }
        lines.addAll(reference);
        return briefing + "\n\n" + String.join("\n", lines);
    }

    /** str.splitlines() for \n and \r\n text. */
    public static List<String> splitlines(String text) {
        List<String> out = new ArrayList<>();
        if (text.isEmpty()) return out;
        String[] parts = text.split("\r\n|\n|\r", -1);
        for (int i = 0; i < parts.length; i++) {
            if (i == parts.length - 1 && parts[i].isEmpty()) break;
            out.add(parts[i]);
        }
        return out;
    }

    static String fact(Map<String, Object> facts, String key) {
        Object v = facts.get(key);
        return v == null ? "" : Conditions.pyStr(v);
    }

    static String count(Known item) {
        Map<String, Object> f = item.facts;
        List<String> bits = new ArrayList<>();
        for (String b : new String[]{fact(f, "colour"), fact(f, "kind"),
            Py.truthy(f.get("count")) ? fact(f, "count") + " of them" : "",
            Py.truthy(f.get("length")) ? fact(f, "length") + " tiles long" : "",
            // Gas pumps and generators (Surroundings.fuel): what fuel they hold, for siphoning and refuelling.
            Py.truthy(f.get("fuel")) ? "fuel " + fact(f, "fuel") : "",
            Py.truthy(f.get("condition")) ? "condition " + fact(f, "condition") : "",
            Py.truthy(f.get("connected")) ? (fact(f, "connected").equals("yes") ? "connected to the house" : "not connected") : "",
            fact(f, "wiring").equals("known") ? "you know how to hook it up"
                : fact(f, "wiring").equals("unknown") ? "hooking it up takes Electrical level 3 or the generator magazine read, which you lack" : ""}) {
            if (!b.isEmpty()) bits.add(b);
        }
        return bits.isEmpty() ? "" : " (" + String.join(", ", bits) + ")";
    }

    static String looks(Known item) {
        Map<String, Object> f = item.facts;
        if (item.kind.equals("C")) {
            List<String> kinds = Py.truthy(f.get("holds")) ? Py.split(fact(f, "holds"), "/") : new ArrayList<>();
            List<String> bits = new ArrayList<>();
            String colour = fact(f, "colour");
            if (!colour.isEmpty()) bits.add(colour);
            if (!kinds.isEmpty()) {
                bits.add("holds " + String.join(", ", kinds.subList(0, Math.min(4, kinds.size()))) + (kinds.size() > 4 ? " and more" : ""));
            }
            String cooking = fact(f, "cooking");     // a stove or fire that is on: what is in it, how far along
            if (!cooking.isEmpty()) bits.add("on the heat: " + cooking.replace(" / ", ", "));
            return bits.isEmpty() ? "" : " (" + String.join("; ", bits) + ")";
        }
        if (item.kind.equals("I")) {
            List<String> bits = new ArrayList<>();
            String kind = fact(f, "kind");
            if (!kind.isEmpty()) bits.add(kind);
            if (Py.truthy(f.get("count"))) bits.add(fact(f, "count") + " of them");
            return bits.isEmpty() ? "" : " (" + String.join(", ", bits) + ")";
        }
        List<String> bits = new ArrayList<>();
        if (item.kind.equals("V")) {
            for (String k : new String[]{"model", "colour"}) if (Py.truthy(f.get(k))) bits.add(fact(f, k));
            if (Py.truthy(f.get("fuel"))) bits.add("fuel " + fact(f, "fuel"));
        }
        return bits.isEmpty() ? "" : " (" + String.join(", ", bits) + ")";
    }

    static final Map<String, String> ROUTINE_WORDS = Map.ofEntries(Map.entry("animals.all", "see to all the animals"),
        Map.entry("animals.feed", "feed the animals"), Map.entry("animals.water", "water the animals"),
        Map.entry("animals.eggs", "collect the eggs"), Map.entry("animals.milk", "milk the animals"),
        Map.entry("animals.shear", "shear the sheep"), Map.entry("animals.clean", "clean the coop"),
        Map.entry("animals.treat", "see to the dog's hurts"), Map.entry("garden.all", "tend the garden"),
        Map.entry("garden.water", "water the garden"), Map.entry("garden.harvest", "harvest the garden"),
        Map.entry("garden.grass", "pull up the weeds"), Map.entry("water.fill", "fill the water bottles"),
        Map.entry("generator.refuel", "refuel the generator"), Map.entry("generator.on", "turn the generator on"),
        Map.entry("generator.off", "turn the generator off"), Map.entry("lights.off", "turn the lights off"),
        Map.entry("lights.on", "turn the lights on"), Map.entry("traps.check", "check the traps"),
        Map.entry("media.tv", "watch the Life and Living show on TV"), Map.entry("media.radio", "listen to the radio"));

    /** Her timetable at home (LLMNPC_Schedule: "rounds=on;07:00 animals.feed;09:00 animals.eggs:chicken"), as a
     *  prompt line, or "". */
    static String routineLine(String routine) {
        if (routine == null || routine.isEmpty()) return "";
        List<String> times = new ArrayList<>();
        boolean rounds = true, watch = true;
        for (String part : routine.split(";")) {
            if (part.equals("watch=no")) watch = false;
            else if (part.equals("rounds=off")) rounds = false;
            else if (part.equals("rounds=on")) rounds = true;
            else if (!part.isEmpty()) {
                String[] bits = part.split(" ", 2);
                String[] tw = (bits.length > 1 ? bits[1] : "animals.all").split(":", 2);
                String task = tw[0].contains(".") ? tw[0] : "animals." + tw[0];
                String which = tw.length > 1 && !tw[1].isEmpty() ? " (" + tw[1] + ")" : "";
                times.add(bits[0] + " " + ROUTINE_WORDS.getOrDefault(task, task) + which);
            }
        }
        String between = rounds ? "in between you check on the animals every 20 minutes and do what they need"
            : "no animal checks in between";
        // Set times need a watch (2026-12-12): without one they wait, and she can't take new ones.
        String noWatch = watch ? "" : "; you have no watch, so you can't keep set times"
            + (times.isEmpty() ? "" : " (these wait until you have one)")
            + ": if he asks for one, tell him you'd need a watch (a wristwatch or a pocket watch)";
        return "[your chores timetable at home (kept while you are at your chores there): "
            + (times.isEmpty() ? "no set times" : String.join(", ", times)) + "; " + between + noWatch + "]";
    }

    static String timeLine(Snapshot snap) {
        String utilities = !snap.utilities.isEmpty() ? "; " + snap.utilities : "";
        String day = Lore.dateWords(snap.date);
        return "[time: " + gameClock(snap.gameHours) + (!day.isEmpty() ? ", " + day : "") + (!snap.weather.isEmpty() ? "; weather: " + snap.weather : "") + utilities + "]";
    }

    /** Where she stands in her start (2026-11-28). */
    static String startWords(String phase) {
        if (phase.startsWith("wants:")) {
            return "not travelling with him. He left you to the herd at your house and you got out on your own. You come"
                + " along only once he gives you " + phase.substring(6) + ": until then, if he asks you to come, remind him"
                + " of that, your way, and stay put (never add \"join\")";
        }
        return switch (phase) {
            case "called" -> "shut in this house: its outside doors are locked and a herd of the dead swarms round it. You"
                + " shouted for help to the stranger outside; you don't know his name. You won't walk out into that crowd alone:"
                + " you stay inside until he starts cutting them down, then you come out and fight beside him. From in here you"
                + " cannot reach them: plan wait, and say nothing about fighting them yet";
            case "fighting" -> "out of the house, fighting the herd round your yard beside the stranger who came for you; you don't"
                + " know his name yet. Only the ones at your house: you don't go hunting down the street";
            case "choice" -> "the fight is over: you are talking with the stranger who saved you";
            case "waiting" -> "not travelling with him: when you asked to come along, he said no. You keep to yourself round here"
                + " and stay put. If he asks you to come with him now, you may agree: then add \"join\": true to your reply";
            default -> "shut in this house with the dead all round it; you have met no one";
        };
    }

    static String playerLine(Snapshot snap, String name, double seenAgo, String seenDir) {
        if (!snap.playerInSight) {
            String direction = seenDir != null && !seenDir.isEmpty() ? " to the " + seenDir : "";
            return "P1 " + name + ": out of sight, last seen " + Py.f0(seenAgo) + " s ago" + direction + ".";
        }
        String bleeding = snap.playerBleeding ? ", bleeding" : "";
        String facing = snap.playerFacing != null ? ", facing " + compass(snap.playerFacing[0], snap.playerFacing[1]) : "";
        String holding = snap.playerHolding == null ? "" : !snap.playerHolding.isEmpty() ? ", holding " + snap.playerHolding : ", empty-handed";
        String wearing = !snap.playerWearing.isEmpty() ? ", wearing " + snap.playerWearing : "";
        wearing += !snap.playerLooks.isEmpty() ? ", looks " + snap.playerLooks : "";
        String busy = !snap.playerBusy.isEmpty() ? ", busy " + Interpreter.busyWords(snap.playerBusy) : "";
        // How he is and what he is driving, as she can see it (Notice).
        java.util.Map<String, Integer> drive = Notice.levels(snap.playerDrive);
        if (drive.getOrDefault("driver", 0) == 1) {
            int kph = drive.getOrDefault("kph", 0);
            busy += kph >= 5 ? ", driving at about " + Math.max(10, kph / 10 * 10) + " km/h" : ", at the wheel, stopped";
        }
        return "P1 " + name + ": " + where(snap.x, snap.y, snap.playerX, snap.playerY) + hisPlace(snap) + busy
            + ", health " + Py.f0(snap.playerHealth) + "/100" + bleeding + facing + holding + wearing + ".";
    }

    // Where he is, said the way she would think of it: the same room as her, another room, outdoors, another floor.
    static String hisPlace(Snapshot snap) {
        String floor = snap.playerZ > snap.z + 0.5 ? ", upstairs from you" : snap.playerZ < snap.z - 0.5 ? ", downstairs from you" : "";
        Object[] his = snap.playerRoom;
        if (his == null) return snap.room == null ? ", outdoors" + floor : ", outside" + floor;
        Object[] hers = snap.room;
        if (hers != null && java.util.Arrays.equals(his, hers)) return ", in the same room as you";
        String words = Rooms.roomWords((String) his[0]);
        return words.isEmpty() ? floor : ", in the " + words + floor;
    }

    static List<String> threatLines(Snapshot snap, List<Known> groups) {
        List<String> out = new ArrayList<>();
        if (!groups.isEmpty()) {
            List<String> parts = new ArrayList<>();
            for (Known g : groups) parts.add(threatLine(g, snap));
            out.add("Threats: " + String.join("; ", parts) + ".");
        } else if (snap.unlocatedZombies != 0) {
            out.add("Zombies in view: " + snap.unlocatedZombies + " (exact position unknown).");
        } else {
            out.add("Zombies in view: none.");
        }
        return out;
    }
}
