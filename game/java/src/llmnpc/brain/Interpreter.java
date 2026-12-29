package llmnpc.brain;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import llmnpc.brain.Anchors.Anchor;
import llmnpc.brain.Anchors.Spot;
import llmnpc.brain.Body.Entity;
import llmnpc.brain.Body.ModuleCall;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Body.Sound;
import llmnpc.brain.Conditions.Leaf;
import llmnpc.brain.Conditions.Senses;
import llmnpc.brain.Contract.ModuleSpec;
import llmnpc.brain.Contract.Plan;
import llmnpc.brain.Contract.Step;
import llmnpc.brain.Handles.Known;

/** The interpreter's one front door for the brain (interpreter/interpreter.py). */
public final class Interpreter {
    public static final double PLAYER_HURT_DROP = 5.0, NPC_HURT_DROP = 0.03, HURT_COOLDOWN_S = 10.0,
        THREAT_COOLDOWN_S = 30.0, ANCHOR_PLAYER_NEAR = 6.0, RECENT_S = 120.0, SAME_SPOT_TILES = 0.8;
    public static final int MENTION_MEMORY = 6;
    // Health ebbing with nothing hitting her (bleeding, weak): told at most this often, in game hours. Every
    // few points woke her brain, and she said "it still hurts" again and again (2026-11-16).
    public static final double SLOW_HURT_EVERY_HOURS = 6.0;
    double slowHurtToldAt = Double.NEGATIVE_INFINITY;
    static final double GROUND_SURE_TILES = 3.0;
    static final List<String> POINT_ORDER = List.of("C", "I", "O", "V", "K", "D", "Z");
    static final Set<String> POINT_FILLER = Set.of("large", "small", "big", "low", "high", "tall", "short", "metal",
        "wooden", "wood", "plastic", "steel", "grey", "gray", "white", "black", "red", "blue", "green", "brown", "yellow",
        "the", "and", "light", "dark", "old", "new", "corner", "double", "single");
    static final Pattern HANDLE = Pattern.compile("\\b(P1|[BCDKVOZI]\\d+)\\b");
    static final Map<String, String> REFLEX_NEWS = Map.of(
        "defending", "a zombie got close, so you started defending yourself",
        "retreating", "there were too many to take head on, so you started backing off while fighting",
        "fleeing", "it got too dangerous, so you started running",
        "bandaging", "you started bandaging your wound");
    static final Map<String, String> SCAN_PART = Map.of("B", "buildings", "D", "squares", "C", "squares", "K", "squares",
        "I", "ground", "V", "vehicles");
    static final Set<String> ALL_FLOORS = Set.of("B", "V");
    private static final Pattern LETTERS = Pattern.compile("[a-z]+");

    public record WorldEvent(String text, String trigger) {}

    static Set<String> words(String text) {
        Set<String> out = new LinkedHashSet<>();
        Matcher m = LETTERS.matcher(text.toLowerCase());
        while (m.find()) {
            String w = m.group();
            if (w.length() >= 3 && !POINT_FILLER.contains(w)) out.add(Py.rstrip(w, "s"));
        }
        return out;
    }

    public static boolean namesMatch(Known item, List<String> clicked) {
        if (item.kind.equals("V")) for (String n : clicked) if (n.toLowerCase().contains("vehicle")) return true;
        if (item.kind.equals("K")) for (String n : clicked) if (n.toLowerCase().contains("dead body")) return true;
        Map<String, Object> f = item.facts;
        Set<String> mine = words(item.label);
        mine.addAll(words(Narrator.fact(f, "kind") + " " + Narrator.fact(f, "model") + " " + Narrator.fact(f, "name")));
        for (String name : clicked) {
            for (String w : words(name)) if (mine.contains(w)) return true;
        }
        return false;
    }

    public static String vocabularyReminder(Set<String> modules, Set<String> rules) {
        TreeSet<String> steps = new TreeSet<>(modules);
        steps.add("say");
        if (Places.active != null) steps.add("mark_map");
        List<String> checks = new ArrayList<>();
        for (Conditions.Spec spec : Conditions.SPECS.values()) if (spec.built()) checks.add(spec.name());
        String text = "Reply with JSON only. Steps: " + String.join(", ", steps) + ". Conditions: " + String.join(", ", checks);
        if (!rules.isEmpty()) text += ". Rules: " + String.join(", ", new TreeSet<>(rules));
        return text + ". Targets: P1, handles and anchor ids you were given. Nothing else is accepted.";
    }

    /** Handles and anchors, as the contract checks them. */
    final class Targets implements Contract.Handles {
        @Override
        public String whyNot(String handle, ModuleSpec spec) {
            if (handle != null && anchors.get(handle) != null) {
                return spec.targets.contains("A") ? null : spec.name + " cannot target an anchor";
            }
            return registry.whyNot(handle, spec);
        }

        /** Home (a building anchor) for a step that takes "the building you are in" when left out: left out, when she
         *  is in it. "lights cannot target an anchor" cost a second call on lights and clean (2026-11-26). */
        @Override
        public String substitute(String handle, ModuleSpec spec) {
            Anchors.Anchor a = anchors.get(handle);
            if (a == null || spec.targets.contains("A") || !spec.targets.contains("B") || !"building".equals(a.shape) || snap == null) {
                return handle;
            }
            return a.contains(snap.x, snap.y, snap.z) ? null : handle;
        }
    }

    static Map<String, Integer> counts(String holds) {
        Map<String, Integer> out = new LinkedHashMap<>();
        for (String part : Py.split(Py.split(holds, " and ").get(0), "/")) {
            if (part.isEmpty()) continue;
            String[] p = Py.rpartition(part, " x");
            if (!p[0].isEmpty() && !p[2].isEmpty() && p[2].chars().allMatch(Character::isDigit)) {
                out.put(Py.strip(p[0]), Integer.parseInt(p[2]));
            } else {
                out.put(Py.strip(part), 1);
            }
        }
        return out;
    }

    static String gone(String before, String after, String oldState, String newState) {
        if (before.isEmpty() || oldState == null || !oldState.contains("searched")) return "";
        if (before.contains(" more") && after.isEmpty()) return "";
        Map<String, Integer> old = counts(before), now = counts(after);
        List<String> missing = new ArrayList<>();
        for (Map.Entry<String, Integer> e : old.entrySet()) {
            int left = e.getValue() - now.getOrDefault(e.getKey(), 0);
            if (left > 0) missing.add(left > 1 ? e.getKey() + " x" + left : e.getKey());
        }
        return String.join(", ", missing);
    }

    /**
     * What went from a container less what she now carries: she took that herself (searching, or fetching
     * for a recipe), and "gone since you last looked" for it set her wondering who took it (2026-11-17).
     */
    static String notHers(String gone, Snapshot s) {
        if (gone.isEmpty()) return gone;
        String hers = (s.pack == null ? "" : s.pack) + " | " + (s.holding == null ? "" : s.holding);
        List<String> left = new ArrayList<>();
        for (String each : gone.split(", ")) {
            String name = each.replaceAll(" x\\d+$", "");
            if (!hers.contains(name)) left.add(each);
        }
        return String.join(", ", left);
    }

    static boolean covered(Known item, Snapshot snap) {
        if (!ALL_FLOORS.contains(item.kind) && Py.round(item.z) != Py.round(snap.z)) return false;
        if (snap.scanned == null) return true;
        String part = SCAN_PART.get(item.kind);
        if (item.kind.equals("O")) {
            part = item.key.startsWith("oanimal") ? "animals" : item.key.startsWith("owater") ? "water" : "props";
        }
        return part != null && snap.scanned.contains(part);
    }

    public final Set<String> modules;
    public final Set<String> rules;
    public final boolean locatesZombies;
    public final Handles registry = new Handles();
    public final Anchors.Store anchors = new Anchors.Store(null);
    public final Targets targets = new Targets();
    public final Narrator narrator;
    public String playerName = "Player";
    public final String reminder;
    public Set<String> namedNow = new LinkedHashSet<>();
    public Map<String, Object> pointedSpot;
    public Snapshot snap;
    /** A herd step runs: animals coming off her rope are its doing (tied, penned, let go), not bolting. */
    public boolean herdStepRunning;
    public List<String> mentions = new ArrayList<>();
    public List<String> reference = new ArrayList<>();
    public double threatCalledAt = -THREAT_COOLDOWN_S;
    public int lastThreats = 0;
    /** A zombie this close to him while he is busy: she warns him (2026-11-29). */
    public static final double WARN_TILES = 10.0;
    boolean warnedLast = false;

    /** The nearest zombie she sees to the player, on his floor; infinity when none. */
    static double nearestToPlayer(Snapshot s) {
        double best = Double.POSITIVE_INFINITY;
        for (Entity e : Perception.seenEntities(s)) {
            if (!e.kind.equals("Z") || Math.floor(e.z) != Math.floor(s.playerZ)) continue;
            best = Math.min(best, Perception.distance(s.playerX, s.playerY, e.x, e.y));
        }
        return best;
    }

    /** His timed action (the game's type name) in a few words. */
    static String busyWords(String action) {
        String a = action.toLowerCase();
        if (a.contains("transfer") || a.contains("loot") || a.contains("grab")) return "going through things";
        if (a.contains("fitness") || a.contains("exercise")) return "working out";
        if (a.contains("butcher") || a.contains("cutanimal")) return "butchering";
        if (a.contains("chop")) return "chopping wood";
        if (a.contains("forage")) return "foraging";
        if (a.contains("fish")) return "fishing";
        if (a.contains("wash") || a.contains("cleanblood")) return "washing up";
        if (a.contains("write")) return "writing";
        if (a.contains("fuel") || a.contains("generator")) return "seeing to the generator";
        if (a.contains("moveable")) return "moving furniture";
        if (a.contains("sit") || a.contains("rest")) return "sitting down";
        if (a.contains("read")) return "reading";
        if (a.contains("craft") || a.contains("build") || a.contains("recipe") || a.contains("fix") || a.contains("repair")) return "making or fixing something";
        if (a.contains("eat") || a.contains("drink")) return "eating or drinking";
        if (a.contains("bandage") || a.contains("medical") || a.contains("disinfect") || a.contains("splint")) return "seeing to wounds";
        if (a.contains("barricade") || a.contains("dismantle") || a.contains("disassemble")) return "working on the building";
        if (a.contains("farm") || a.contains("plant") || a.contains("dig") || a.contains("water")) return "working the ground";
        return "with something";
    }
    public double healthTold = 1.0;
    public double playerHealthTold = 100.0;
    public final Map<String, Double> hurtCalledAt = new HashMap<>();
    public double playerSeenAt = 0.0;
    public String playerSeenDir = "";
    public final Set<String> heard = new LinkedHashSet<>();
    static final double MOVING_SOUND_QUIET_S = 10.0, MOVING_SOUND_AGAIN_S = 60.0;
    private final Map<String, Double> movingHeardAt = new HashMap<>(), movingToldAt = new HashMap<>();
    public boolean news = false;

    public Interpreter(String profileLabel, Set<String> modules, boolean locatesZombies, Set<String> rules) {
        this.modules = modules;
        this.rules = new LinkedHashSet<>(rules == null ? Set.of() : rules);
        this.locatesZombies = locatesZombies;
        this.narrator = new Narrator(profileLabel);
        this.reminder = vocabularyReminder(modules, this.rules);
    }

    // ------------------------------------------------------------------ up: engine to brain

    public List<WorldEvent> observe(Snapshot s, double now) {
        Snapshot last = snap;
        snap = s;
        List<WorldEvent> events = new ArrayList<>();
        if (s.playerInSight) {
            playerSeenAt = now;
            playerSeenDir = Narrator.compass(s.playerX - s.x, s.playerY - s.y);
        }
        // Not met, or not told: he is no one she knows by name (the start, 2026-11-28).
        if (!s.playerName.isEmpty()) playerName = s.playerName;
        else if (!s.recruited) playerName = "Player";
        updateHandles(s, now, events);
        int threats = updateThreats(s, now);
        if (last == null) {
            lastThreats = threats;
            healthTold = s.health;
            playerHealthTold = s.playerHealth;
            return events;
        }
        // Zombies in view are only noted (2026-11-29: zombies are everywhere and he sees them himself). She warns
        // him only while he is busy (looting, reading, making something ...) and one comes close to him.
        if (threats != 0 && lastThreats == 0) {
            events.add(new WorldEvent(threats + (threats == 1 ? " zombie" : " zombies") + " came into view", "threat_seen"));
        } else if (threats == 0 && lastThreats != 0) {
            events.add(new WorldEvent("no zombies in view any more", "threat_cleared"));
        }
        lastThreats = threats;
        double nearHim = nearestToPlayer(s);
        // Not while they ride together (2026-12-16: he read in the car, a zombie came within 9 tiles, and
        // she got out to fight it): in a car nothing on foot is "coming close while he is busy".
        boolean warn = !s.playerBusy.isEmpty() && nearHim <= WARN_TILES && !s.riding.equals("seated") && !s.riding.equals("waiting");
        if (warn && !warnedLast && now - threatCalledAt >= THREAT_COOLDOWN_S) {
            threatCalledAt = now;
            events.add(new WorldEvent("a zombie is coming close to " + playerName + " (" + Py.f0(nearHim) + " tiles from him) while he is"
                + " busy " + busyWords(s.playerBusy) + " and may not see it", "threat_new"));
        }
        warnedLast = warn;
        if (!s.reflex.isEmpty() && !s.reflex.equals(last.reflex)) {
            events.add(new WorldEvent(REFLEX_NEWS.get(s.reflex), "reflex_fired"));
        }
        if (!s.selfCare.isEmpty() && !s.selfCare.equals(last.selfCare)) {
            String words = Needs.careWords(s.selfCare);
            if (!words.isEmpty()) events.add(new WorldEvent(words, "self_care"));
        }
        if (s.playerInSight) {
            if (playerHealthTold - s.playerHealth >= PLAYER_HURT_DROP) {
                playerHealthTold = s.playerHealth;
                events.add(new WorldEvent("player hurt, health now " + Py.f0(s.playerHealth), hurtTrigger("player_hurt", now)));
            }
            playerHealthTold = Math.max(playerHealthTold, s.playerHealth);
            if (s.playerBleeding && !last.playerBleeding) events.add(new WorldEvent("player started bleeding", "player_hurt"));
        }
        if (healthTold - s.health >= NPC_HURT_DROP) {
            healthTold = s.health;
            boolean struck = threats != 0 || s.fighting || s.defending;
            if (s.asleep) {
                // Asleep she feels nothing; her body wakes her if it matters (NpcCare).
            } else if (struck || s.worldHours < 0) {
                events.add(new WorldEvent("you were hurt, health now " + Py.f0(s.health * 100), hurtTrigger("npc_hurt", now)));
            } else if (s.worldHours - slowHurtToldAt >= SLOW_HURT_EVERY_HOURS) {
                slowHurtToldAt = s.worldHours;
                // Why, when her body shows it: "losing health slowly" alone read as the player bleeding, and she
                // bandaged him while her heavy load was what hurt her (2026-11-26).
                String why = Brain.level(s.needs, "heavyload") >= 2 ? " (your heavy load hurts you as you walk: carry less; the drop step with item heavy sets down the heaviest things first)"
                    : s.bleeding || !s.wounds.isEmpty() ? " (your own wounds)"
                    : Brain.level(s.needs, "hungry") >= 3 ? " (you are starving)"
                    : Brain.level(s.needs, "thirst") >= 3 ? " (you are parched)"
                    : Brain.level(s.needs, "sick") >= 2 ? " (you are sick)" : "";
                events.add(new WorldEvent("you yourself (not the player) are still losing health slowly" + why + ", health now "
                    + Py.f0(s.health * 100), "npc_hurt"));
            }
        }
        healthTold = Math.max(healthTold, s.health);
        if (!s.place.isEmpty() && !s.place.equals(last.place)) events.add(new WorldEvent("you entered " + s.place, "place_entered"));
        // An animal off her rope that no herd step let go: it bolted (scared animals flee and the rope is lost).
        if (!last.leading.isEmpty() && !herdStepRunning) {
            List<String> ledNow = new ArrayList<>(List.of(s.leading.isEmpty() ? new String[0] : s.leading.split("/")));
            for (String was : last.leading.split("/")) {
                if (!ledNow.remove(was)) {
                    events.add(new WorldEvent("the " + was + " broke loose from your rope and is on its own now (the rope went"
                        + " with it); you are no longer leading it", "animal_loose"));
                }
            }
        }
        for (Sound sound : Perception.heardSounds(s)) {
            String tag = sound.label() + ":" + Py.f0(sound.x()) + ":" + Py.f0(sound.y());
            // A sound that moves (a car driving by) is a new spot every tile: it told her "you heard an engine" over
            // thirty times in twenty seconds (play, 2026-12-20). Such a sound is told once, and again only
            // after it has been quiet or a minute has gone by.
            // Any other noise that goes on from tile to tile is one noise from one side, told the same way.
            boolean moves = sound.label().equals("an engine") || sound.label().equals("a car alarm or horn");
            String going = moves ? sound.label() : sound.label() + " " + Narrator.compass(sound.x() - s.x, sound.y() - s.y);
            Double last2 = movingHeardAt.get(going);
            movingHeardAt.put(going, now);
            // Not a zombie's groan: each one heard is a zombie she must know of (2026-12-21: the filter ran
            // before the check that wakes her for one near him).
            boolean groaning = sound.label().startsWith("a zombie groaning");
            if (!groaning && last2 != null && now - last2 < MOVING_SOUND_QUIET_S && now - movingToldAt.getOrDefault(going, -1e9) < MOVING_SOUND_AGAIN_S) {
                if (!moves) heard.add(tag);
                continue;
            }
            if (moves) heard.remove(tag);
            if (heard.add(tag)) {
                movingToldAt.put(going, now);
                // A zombie heard close to him while he is busy wakes her brain (as one seen does); other sounds wait for
                // its next look.
                boolean groan = sound.label().startsWith("a zombie groaning");
                boolean nearHimBusy = groan && !s.playerBusy.isEmpty() && Perception.distance(s.playerX, s.playerY, sound.x(), sound.y()) <= WARN_TILES;
                events.add(new WorldEvent("you heard " + sound.label() + " to the " + Narrator.compass(sound.x() - s.x, sound.y() - s.y),
                    nearHimBusy ? "zombie_heard" : "sound_heard"));
            }
        }
        return events;
    }

    private String hurtTrigger(String trigger, double now) {
        if (now - hurtCalledAt.getOrDefault(trigger, -HURT_COOLDOWN_S) < HURT_COOLDOWN_S) return "told";
        hurtCalledAt.put(trigger, now);
        return trigger;
    }

    private void updateHandles(Snapshot s, double now, List<WorldEvent> events) {
        List<Entity> seen = Perception.seenEntities(s);
        Set<String> listed = new LinkedHashSet<>();
        for (Entity e : s.entities) listed.add(e.key);
        Set<String> seenKeys = new LinkedHashSet<>();
        for (Entity e : seen) seenKeys.add(e.key);
        Map<String, Integer> listedOf = new HashMap<>();
        for (Entity e : s.entities) listedOf.merge(e.kind, 1, Integer::sum);
        for (Entity entity : seen) {
            if (!entity.kind.equals("Z") && !registry.byKey.containsKey(entity.key)) {
                Known twin = sameThing(entity, listed);
                if (twin != null) registry.rekey(twin, entity.key);
            }
        }
        for (Known item : registry.things()) {
            if (!seenKeys.contains(item.key)) item.inView = false;
            if (!listed.contains(item.key) && item.kind.equals("B")) item.state = "";
            double[] rm = s.scanRanges.getOrDefault(item.kind, new double[]{s.scanRadius, 0});
            double reach = rm[0];
            // Things on the ground are listed only in sight: one behind a wall within reach is not gone. Gas cans
            // seen outside were forgotten as she stepped indoors, and "grab the gas can out there" got "I don't see
            // one" (2026-11-26). Close by she surely sees them.
            if (item.kind.equals("I")) reach = Math.min(reach, GROUND_SURE_TILES);
            int most = (int) rm[1];
            if (!listed.contains(item.key) && Perception.distance(s.x, s.y, item.x, item.y) <= reach
                    && (most == 0 || listedOf.getOrDefault(item.kind, 0) < most) && covered(item, s)) {
                registry.forget(item.handle);
                news = true;
            }
        }
        for (Entity entity : seen) {
            if (entity.kind.equals("Z")) continue;
            String before = registry.byKey.get(entity.key);
            String oldState = before != null ? registry.known.get(before).state : null;
            String oldHolds = before != null ? Narrator.fact(registry.known.get(before).facts, "holds") : "";
            Object[] r = registry.see(entity, now);
            Known item = (Known) r[0];
            boolean isNew = (Boolean) r[1];
            String g = notHers(gone(oldHolds, Narrator.fact(item.facts, "holds"), oldState, item.state), s);
            if (!g.isEmpty()) {
                item.notes.put("gone", g);
                item.notes.put("gone_at", now);
                events.add(new WorldEvent(item.handle + " " + item.label + ": gone since you last looked: " + g, "contents_changed"));
            }
            if (isNew || !java.util.Objects.equals(oldState, item.state)) news = true;
        }
        registry.expire(now);
    }

    private Known sameThing(Entity entity, Set<String> listed) {
        for (Known item : registry.things()) {
            if (entity.kind.equals("C") && item.kind.equals("O") && "yes".equals(item.facts.get("container"))
                    && !listed.contains(item.key) && item.key.endsWith("_" + (long) entity.x + "_" + (long) entity.y)) {
                item.kind = "C";
                return item;
            }
            if (item.kind.equals(entity.kind) && item.label.equals(entity.label) && !listed.contains(item.key)
                    && Py.round(item.z) == Py.round(entity.z)
                    && Perception.distance(item.x, item.y, entity.x, entity.y) <= SAME_SPOT_TILES) {
                return item;
            }
        }
        return null;
    }

    private int updateThreats(Snapshot s, double now) {
        List<Entity> zombies = new ArrayList<>();
        for (Entity e : Perception.seenEntities(s)) if (e.kind.equals("Z")) zombies.add(e);
        for (Known group : registry.groups()) group.inView = false;
        int total = s.unlocatedZombies;
        for (List<Entity> members : Perception.groupZombies(zombies)) {
            Set<String> keys = new LinkedHashSet<>();
            for (Entity m : members) keys.add(m.key);
            Known group = registry.seeGroup(keys, now);
            double min = Double.MAX_VALUE, max = -Double.MAX_VALUE, sx = 0, sy = 0;
            for (Entity m : members) {
                double gap = Perception.distance(s.x, s.y, m.x, m.y);
                min = Math.min(min, gap);
                max = Math.max(max, gap);
                sx += m.x;
                sy += m.y;
            }
            double previous = group.nearest;
            group.count = members.size();
            group.x = sx / members.size();
            group.y = sy / members.size();
            group.nearest = min;
            group.farthest = max;
            group.closing = previous != 0 && previous - group.nearest > 0.05;
            total += members.size();
        }
        return total;
    }

    /** What the player right-clicked: {line for her briefing, short label}. */
    @SuppressWarnings("unchecked")
    public String[] pointed(Map<String, Object> spot) {
        double cx = Py.toDouble(spot.get("x")) + 0.5, cy = Py.toDouble(spot.get("y")) + 0.5, z = Py.toDouble(spot.get("z"));
        // Only under his mouse as he spoke: a likely referent for "this", never where "here" is.
        boolean cursor = Boolean.TRUE.equals(spot.get("cursor"));
        // An item in his inventory or hers (the inventory menu, 2026-11-20): the thing, not a spot.
        String itemName = spot.get("item") instanceof String n ? n : null;
        String holder = String.valueOf(spot.getOrDefault("holder", "there"));
        if (itemName != null && holder.equals("his")) {
            return new String[]{"The player is pointing at his own " + itemName + ", in his inventory (he right-clicked it there):"
                + " \"this\" or \"it\" means that thing he carries. To take it from him to carry, use the take step.", "his " + itemName};
        }
        if (itemName != null && holder.equals("hers")) {
            return new String[]{"The player is pointing at your " + itemName + ", among your own things (he right-clicked it"
                + " there): \"this\" or \"it\" means that thing you carry. To hand it to him, use the give step.", "your " + itemName};
        }
        if (!cursor) pointedSpot = spot;
        List<String> clicked = spot.get("names") instanceof List<?> l ? (List<String>) l : new ArrayList<>();
        // A zombie, an animal or a person he marked (the bridge names it "zombie: a man in ..."): that one, by where
        // it is and what it wears. Zombies are known to her in groups, so the group it belongs to is named too.
        // (2026-12-20: "see that zombie over there" was "a spot ... you know nothing more of what is there".)
        String marked = clicked.isEmpty() ? "" : clicked.get(0);
        // Herself (2026-12-22: it read "a spot right next to you with Amy on it", and she asked "What, me?").
        if (marked.startsWith("self: ") && !cursor) {
            return new String[]{"The player is pointing at you (he marked you): \"this\", \"that\" or \"this one\" means you.", "you"};
        }
        if (marked.startsWith("zombie: ") || marked.startsWith("person: ") || marked.startsWith("animal: ")) {
            String where = snap != null ? Narrator.where(snap.x, snap.y, cx, cy) : "there";
            String what = marked.startsWith("animal: ") ? "the " + marked.substring(8) : "the " + marked.replace(": a ", ", a ");
            String group = "";
            boolean seen = false;
            if (marked.startsWith("zombie: ") && snap != null) {
                Entity nearest = null;
                double gapBest = 2.5;
                for (Entity e : Perception.seenEntities(snap)) {
                    if (!e.kind.equals("Z") || Math.abs(e.z - z) > 0.5) continue;
                    double gap = Math.hypot(e.x - cx, e.y - cy);
                    if (gap <= gapBest) {
                        nearest = e;
                        gapBest = gap;
                    }
                }
                seen = nearest != null;
                if (nearest != null) {
                    for (Known k : registry.groups()) {
                        if (k.members.contains(nearest.key)) group = k.members.size() > 1 ? ", one of " + k.handle : ", " + k.handle;
                    }
                }
            }
            String label = what + ", " + where + group;
            String sight = marked.startsWith("zombie: ") && !seen ? " You cannot see it from where you are; what it wears is what he sees." : "";
            return new String[]{"The player is pointing at " + label + " (he marked that one): \"that one\", \"him\", \"her\" or \"it\" means"
                + " that one" + (marked.startsWith("animal: ") ? "." : ", and what it wears is as told here.")
                + (marked.startsWith("zombie: ") ? " Asked to get, kill or fight it, plan fight: that fight is for this one alone." : "") + sight, label};
        }
        Known best = null;
        double bestScore = Double.POSITIVE_INFINITY;
        for (Known item : registry.things()) {
            if (!POINT_ORDER.contains(item.kind) || Math.abs(item.z - z) > 0.5) continue;
            double gap = Math.hypot(item.x - cx, item.y - cy);
            double reach = item.kind.equals("V") ? 3.0 : 1.6;
            // Bare ground (nothing there has a name): the spot itself is meant, not the bush a tile away. Only what
            // stands on that square counts, or a zombie beside it (it moves, and stands taller than its tile).
            if (clicked.isEmpty() && !item.kind.equals("V") && !item.kind.equals("Z")) reach = 0.75;
            if (gap > reach) continue;
            if (!clicked.isEmpty() && !namesMatch(item, clicked)) continue;
            double score = POINT_ORDER.indexOf(item.kind) * 2 + gap;
            if (score < bestScore) {
                best = item;
                bestScore = score;
            }
        }
        String names = String.join(", ", clicked.subList(0, Math.min(4, clicked.size())));
        if (best != null) {
            String label = best.handle + " " + best.label;
            if (cursor) {
                return new String[]{"The player's mouse is over " + label + " as he speaks: if he says \"this\", \"that\" or \"it\" "
                    + "without naming something else, he most likely means that.", label};
            }
            if (itemName != null && !itemName.isEmpty() && !best.kind.equals("I")) {
                return new String[]{"The player is pointing at " + itemName + ", inside " + label + " (he right-clicked it in"
                    + " the loot window): \"this\" or \"it\" means that item. To take it, search that container with"
                    + " a word from the item's name as the tag.", itemName + " in " + label};
            }
            return new String[]{"The player is pointing at " + label + " (he marked it): \"this\" or \"it\" means that.", label};
        }
        if (cursor) {
            // Nothing she knows under it: a bare spot under his mouse tells her little.
            String names2 = String.join(", ", clicked.subList(0, Math.min(4, clicked.size())));
            String here2 = (snap != null ? "a spot " + Narrator.where(snap.x, snap.y, cx, cy) : "a spot")
                + (!names2.isEmpty() ? " with " + names2 + " on it" : "");
            return new String[]{"The player's mouse is over " + here2 + " as he speaks (he did not click it): if he says "
                + "\"this\" or \"that\" without naming something else, he may mean that.", here2};
        }
        Known building = null;
        List<Integer> corners = new ArrayList<>();
        for (String n : Py.split(String.valueOf(spot.getOrDefault("building", "")), ":")) {
            String t = Py.lstrip(n, "-");
            if (!t.isEmpty() && t.chars().allMatch(Character::isDigit)) corners.add(Integer.parseInt(n));
        }
        if (corners.size() == 4) {
            for (Known item : registry.things()) {
                if (item.kind.equals("B") && corners.get(0) <= item.x && item.x <= corners.get(2)
                        && corners.get(1) <= item.y && item.y <= corners.get(3)) {
                    building = item;
                    break;
                }
            }
        }
        String here = (snap != null ? "a spot " + Narrator.where(snap.x, snap.y, cx, cy) : "a spot")
            + (!names.isEmpty() ? " with " + names + " on it" : "");
        if (itemName != null && !itemName.isEmpty()) here = itemName + " at " + here;
        String label = building != null ? here + ", in " + building.handle + " " + building.label : here;
        if (itemName == null) {
            Anchor there = new Anchor(Anchors.POINTED, "where he pointed", "point", Math.floor(cx), Math.floor(cy),
                Math.floor(cx) + 1, Math.floor(cy) + 1, (long) z, null);
            there.shape = "spot";
            anchors.pointed = there;
        }
        return new String[]{"The player is pointing at " + label + " (he marked it; you know nothing more of what "
            + "is there, so asked what it is, say you can't make it out from here, and do not name another thing "
            + "that happens to be near): \"this\", \"it\" or \"here\" means that" + (itemName == null ? ", and to go there now the target is "
            + Anchors.POINTED : "") + ". If he wants to meet there, go there later or have "
            + "you remember it, add an anchor with a short name of your choosing (\"meeting spot\"): it is made "
            + "there.", label};
    }

    /** "x y z" of the zombie he marked with his newest line, or empty: a fight planned for that line is for that one. */
    public String markedZombieAt() {
        Map<String, Object> spot = pointedSpot;
        if (spot == null || !(spot.get("names") instanceof List<?> l) || l.isEmpty() || !String.valueOf(l.get(0)).startsWith("zombie: ")) return "";
        return Py.f0(Py.toDouble(spot.get("x"))) + " " + Py.f0(Py.toDouble(spot.get("y"))) + " " + Py.f0(Py.toDouble(spot.get("z")));
    }

    /** Rank what the player may be referring to, before the prompt is built. */
    public void hear(String text) {
        reference = new ArrayList<>();
        namedNow = new LinkedHashSet<>();
        for (Anchor a : anchors.mentioned(text)) namedNow.add(a.id);
        pointedSpot = null;
        if (snap == null) return;
        // Zombies in view are candidates too: "the zombie in here with me" could only ever match a dead
        // one, since things() leaves out live groups (2026-11-14).
        List<Known> pool = new ArrayList<>(registry.things());
        pool.addAll(registry.groups());
        Ranking.Reference ref = Ranking.rank(text, pool, snap, new LinkedHashSet<>(mentions));
        reference = ref.lines(snap);
        for (Anchor a : anchors.mentioned(text)) reference.add("The player means anchor " + a.id + " (" + a.name + ").");
        if (ref.likely != null) {
            Log.info("interp", "likely target " + ref.likely.handle + " for " + Py.repr(text));
            mention(ref.likely.handle);
        }
    }

    private void mention(String handle) {
        mentions.add(handle);
        if (mentions.size() > MENTION_MEMORY) mentions = new ArrayList<>(mentions.subList(mentions.size() - MENTION_MEMORY, mentions.size()));
    }

    public String render(String currentStep, List<String> events, List<String> conversation, String memory, double now) {
        List<Known> recent = new ArrayList<>();
        for (Known k : registry.things()) if (k.inView || now - k.lastSeen <= RECENT_S) recent.add(k);
        double[] here = snap != null ? new double[]{snap.x, snap.y} : null;
        String text = narrator.render(snap, playerName, recent, registry.groups(), currentStep, events, conversation,
            reference, memory, now - playerSeenAt, playerSeenDir, anchors.promptLine(here));
        reference = new ArrayList<>();
        news = false;
        return text + "\n" + reminder;
    }

    // ------------------------------------------------------------------ down: brain to engine

    public Plan validate(String replyText) {
        Plan plan = Contract.validatePlan(replyText, targets, modules, rules, places());
        for (Step step : plan.steps) if (step.target != null && !step.target.equals(Handles.PLAYER)) mention(step.target);
        if (plan.mission && !plan.steps.isEmpty()) {
            dropCarriedRules(plan);
            checkSight(plan);
        }
        return plan;
    }

    private void dropCarriedRules(Plan plan) {
        for (Step step : plan.steps) {
            List<String> kept = new ArrayList<>();
            for (String rule : step.rules) {
                String area = rule.contains("(") ? rule.substring(rule.indexOf('(') + 1, rule.length() - 1) : "";
                if (!area.isEmpty() && !namedNow.contains(area) && anchors.ids().contains(area)) {
                    plan.rejections.add(step.module + ": rule " + rule + " dropped: the player did not name " + area + " in this order");
                    continue;
                }
                kept.add(rule);
            }
            step.rules = kept;
        }
    }

    private List<double[]> wherePhasesRun(Plan plan) {
        double x = snap.x, y = snap.y;
        List<double[]> spots = new ArrayList<>();
        for (Step step : plan.steps) {
            if (step.module.equals("move_dir") && Contract.DIRECTIONS.containsKey((String) step.params.get("direction"))) {
                double[] d = Contract.DIRECTIONS.get((String) step.params.get("direction"));
                double scale = Py.toDouble(step.params.get("tiles")) / Math.hypot(d[0], d[1]);
                x += d[0] * scale;
                y += d[1] * scale;
            } else if ((step.module.equals("move_to") || step.module.equals("follow")) && step.target != null) {
                ModuleCall call = resolveTarget(step);
                if (call != null && call.x != null) {
                    x = call.x;
                    y = call.y;
                }
            }
            spots.add(new double[]{x, y});
        }
        return spots;
    }

    private void checkSight(Plan plan) {
        List<double[]> spots = wherePhasesRun(plan);
        for (int i = 0; i < plan.steps.size(); i++) {
            Step step = plan.steps.get(i);
            double x = spots.get(i)[0], y = spots.get(i)[1];
            if (step.until == null) continue;
            List<Anchor> blind = new ArrayList<>();
            for (Leaf leaf : Conditions.leaves(step.until)) {
                Anchor anchor = leaf.spec.args().equals(List.of("area")) ? anchors.get((String) leaf.args.get(0)) : null;
                if (anchor == null) continue;
                double[] c = anchor.center();
                double reach = Math.hypot(anchor.x2 - anchor.x1, anchor.y2 - anchor.y1) / 2;
                if (Perception.distance(x, y, c[0], c[1]) - reach > Perception.SIGHT_RANGE) blind.add(anchor);
            }
            boolean listens = false;
            for (Leaf leaf : Conditions.leaves(step.until)) if (leaf.spec.name().equals("player_says")) listens = true;
            if (blind.isEmpty() || listens) continue;
            List<Conditions.Cond> items = new ArrayList<>();
            items.add(step.until);
            items.add(Conditions.parseLeaf("player_says(now)", null));
            step.until = newGroup("any", items);
            String warning = "I won't see " + blind.get(0).name + " from there. Say now when it's time.";
            plan.say = Py.strip(plan.say + " " + warning);
            Log.info("interp", "accept-time check: " + blind.get(0).id + " out of sight from phase " + step.describe());
        }
    }

    static Conditions.Group newGroup(String mode, List<Conditions.Cond> items) {
        return new Conditions.Group(mode, items);
    }

    private static final Pattern PARTIAL_TAIL = Pattern.compile("[\\s,(]*\\b[BCDKVOZI]\\d*$");
    private static final Pattern DOUBLE_THE = Pattern.compile("(?i)\\b(the|that|this) the\\b");
    private static final Pattern SENTENCE_THE = Pattern.compile("(^|[.!?]\\s+)(the|that one)\\b");
    private static final Pattern SPACE_PUNCT = Pattern.compile("\\s+([,.!?])");

    /** Her words without handles ("this house, B9" is "this house", HOME is "home"). */
    public String spoken(String text, boolean partial) {
        if (partial) text = PARTIAL_TAIL.matcher(text).replaceAll("");
        Set<String> found = new LinkedHashSet<>();
        Matcher hm = HANDLE.matcher(text);
        while (hm.find()) found.add(hm.group(1));
        List<String> handles = new ArrayList<>(found);
        handles.sort((a, b) -> Integer.compare(b.length(), a.length()));
        for (String handle : handles) {
            Known item = registry.known.get(handle);
            String label = handle.equals(Handles.PLAYER) ? "you" : item != null ? item.label.toLowerCase() : "";
            List<String> labelWords = Py.split(label);
            String last = !label.isEmpty() && !labelWords.isEmpty() ? Pattern.quote(labelWords.get(labelWords.size() - 1)) : null;
            String h = Pattern.quote(handle);
            text = text.replaceAll("\\s*\\(" + h + "\\)", "");
            text = Pattern.compile(",\\s*" + h + "\\s*,(\\s+(?:is|are|was|were|looks|seems|sits|stands|has)\\b)")
                .matcher(text).replaceAll("$1");
            text = Pattern.compile(",\\s*" + h + "\\s*,").matcher(text).replaceAll(",");
            if (last != null) {
                text = Pattern.compile("(?i)\\b(" + last + ")\\s*,?\\s*" + h + "\\b").matcher(text).replaceAll("$1");
                text = Pattern.compile("\\b" + h + "\\s+(?=(?i:" + last + ")\\b)").matcher(text).replaceAll("");
            }
            String name = handle.equals(Handles.PLAYER) ? label : !label.isEmpty() ? "the " + label : "that one";
            text = Pattern.compile("\\b" + h + "\\b").matcher(text).replaceAll(Matcher.quoteReplacement(name));
        }
        for (Anchor a : anchors.anchors.values()) {
            text = Pattern.compile("\\b" + Pattern.quote(a.id) + "\\b").matcher(text).replaceAll(Matcher.quoteReplacement(a.name));
        }
        text = DOUBLE_THE.matcher(text).replaceAll("$1");
        text = SENTENCE_THE.matcher(text).replaceAll(m -> Matcher.quoteReplacement(m.group(1) + Py.capitalize(m.group(2))));
        return Py.strip(SPACE_PUNCT.matcher(text).replaceAll("$1"));
    }

    public Map<String, String> places() {
        Map<String, String> out = new LinkedHashMap<>();
        for (Known k : registry.known.values()) out.put(k.handle, k.kind.equals("D") && "door".equals(k.label) ? "door" : "handle");
        for (Anchor a : anchors.anchors.values()) out.put(a.id, a.kind);
        if (anchors.pointed != null) out.put(anchors.pointed.id, anchors.pointed.kind);
        return out;
    }

    /** The player named a place or thing; the shape comes from where the player stands. */
    @SuppressWarnings("unchecked")
    public String defineAnchor(Map<String, Object> wanted) {
        Snapshot s = snap;
        if (s == null) return "could not remember that place: you do not know where you are";
        boolean near = Math.hypot(s.x - s.playerX, s.y - s.playerY) <= ANCHOR_PLAYER_NEAR;
        Spot spot;
        String who;
        if (pointedSpot != null) {
            List<Integer> corners = new ArrayList<>();
            for (String n : Py.split(String.valueOf(pointedSpot.getOrDefault("building", "")), ":")) {
                String t = Py.lstrip(n, "-");
                if (!t.isEmpty() && t.chars().allMatch(Character::isDigit)) corners.add(Integer.parseInt(n));
            }
            double[] b = corners.size() == 4 ? new double[]{corners.get(0), corners.get(1), corners.get(2), corners.get(3)} : null;
            spot = new Spot(Py.toDouble(pointedSpot.get("x")) + 0.5, Py.toDouble(pointedSpot.get("y")) + 0.5,
                Py.toDouble(pointedSpot.get("z")), null, b);
            who = "where the player pointed";
        } else if (s.playerInSight || near) {
            spot = new Spot(s.playerX, s.playerY, s.playerZ, s.playerRoom, s.playerBuilding);
            who = "where the player stands";
        } else {
            spot = new Spot(s.x, s.y, s.z, s.room, null);
            who = "where you stand";
        }
        Object[] thing = null;
        if ("object".equals(wanted.get("kind"))) {
            Known item = registry.known.get((String) wanted.get("target"));
            if (item == null) return "could not remember " + wanted.get("name") + ": " + wanted.get("target") + " is not something you know";
            thing = new Object[]{item.key, item.x, item.y, item.z};
        }
        Anchor same = anchors.findByName((String) wanted.get("name"));
        if (same != null && !namedNow.contains(same.id)) return "kept anchor " + same.id + " where it was: the player did not name it just now";
        Set<String> taken = anchors.ids();
        taken.add(Anchors.POINTED);
        if (same != null) taken.remove(same.id);
        if (same == null && anchors.size() >= Anchors.MAX_ANCHORS) return "could not remember " + wanted.get("name") + ": too many places named already";
        Object[] proposed = Anchors.propose((String) wanted.get("name"), (String) wanted.get("kind"), (String) wanted.get("shape"),
            spot, taken, wanted.get("size"), (List<String>) wanted.get("aliases"), thing);
        Anchor anchor = (Anchor) proposed[0];
        if (anchor == null) return "could not remember " + wanted.get("name") + ": " + proposed[1];
        if (same != null) anchor.id = same.id;
        if (anchor.id.equals("HOME")) {
            // Home is the property (2026-12-10): the yard by its fences round the house he stands in, and what he
            // drew or marked for his animals before, when it is still near.
            if (who.equals("where the player stands") && anchor.kind.equals("area")) anchor.parts.addAll(Anchors.parseParts(s.playerYard, "yard"));
            if (same != null) {
                double[] c = anchor.center();
                for (Anchors.Part p : same.parts) {
                    if (!p.from.equals("yard") && Math.hypot((p.x1 + p.x2) / 2 - c[0], (p.y1 + p.y2) / 2 - c[1]) <= 80) anchor.parts.add(p);
                }
            }
        }
        anchors.put(anchor);
        Log.info("interp", "anchor defined: " + anchor.promptText());
        return (same != null ? "updated" : "remembered") + " anchor " + anchor.promptText() + ", " + who;
    }

    public ModuleCall resolveAnchor(Step step) {
        Anchor a = anchors.get(step.target);
        if (a == null) return null;
        double[] c = a.center();
        return new ModuleCall(step.module, "anchor:" + a.id, c[0], c[1], (double) a.z, new LinkedHashMap<>(step.params));
    }

    public Senses senses() {
        Snapshot s = snap;
        if (s == null) return null;
        Senses out = new Senses();
        out.moduleState = "running";
        out.health = s.health * 100;
        out.playerHealth = s.playerInSight ? s.playerHealth : null;
        if (locatesZombies) {
            out.zombies = new ArrayList<>();
            for (Entity e : Perception.seenEntities(s)) if (e.kind.equals("Z")) out.zombies.add(new double[]{e.x, e.y});
        }
        out.unlocatedZombies = s.unlocatedZombies;
        out.x = s.x;
        out.y = s.y;
        out.player = s.playerInSight ? new double[]{s.playerX, s.playerY, s.playerZ} : null;
        out.areas = new HashMap<>(anchors.anchors);
        if (anchors.pointed != null) out.areas.put(anchors.pointed.id, anchors.pointed);
        out.sightRange = Perception.SIGHT_RANGE;
        out.spotOf = name -> {
            Known k = registry.known.get(name);
            if (k != null) return new double[]{k.x, k.y, k.z};
            Anchor a = anchors.get(name);
            if (a == null) return null;
            double[] c = a.center();
            return new double[]{c[0], c[1], a.z};
        };
        return out;
    }

    public List<String> engineRules(List<String> ruleList) {
        List<String> out = new ArrayList<>();
        for (String rule : ruleList) {
            String[] p = Py.partition(rule, "(");
            String name = p[0], arg = Py.rstrip(p[2], ")");
            if (name.equals("targets_in") || name.equals("stay_in")) {
                Anchor a = anchors.get(arg);
                if (a == null) return null;
                out.add(name + "=" + Py.f0(a.x1) + ":" + Py.f0(a.y1) + ":" + Py.f0(a.x2) + ":" + Py.f0(a.y2));
            } else {
                out.add(rule);
            }
        }
        return out;
    }

    public ModuleCall resolve(Step step) {
        ModuleCall call = resolveTarget(step);
        if (call != null) call.handle = step.target;
        if (call != null && call.params.get("to") instanceof String to) resolveTo(call, to);
        if (call != null && !step.rules.isEmpty()) {
            List<String> r = engineRules(step.rules);
            if (r == null) return null;
            call.params.put("rules", r);
        }
        return call;
    }

    /** Hauling's second place ("to"): its engine key and where it is, as the target's are. */
    private void resolveTo(ModuleCall call, String to) {
        Snapshot s = snap;
        String key = "";
        double[] at = null;
        Anchor a = anchors.get(to);
        Known item = registry.known.get(to);
        // Walking there, the cupboard was dropped from her list and listed again under a new name, and the haul had
        // nowhere to go (2026-12-26). The place is still the same; the job itself looks whether it is there.
        if (item == null) item = registry.lost.get(to);
        if (to.equals("SORT")) {
            key = "sort";
        } else if (to.equals(Handles.PLAYER) && s != null) {
            key = "player";
            at = new double[]{s.playerX, s.playerY, s.playerZ};
        } else if (a != null) {
            key = "anchor:" + a.id;
            double[] c = a.center();
            at = new double[]{c[0], c[1], a.z};
        } else if (item != null) {
            key = item.key;
            at = new double[]{item.x, item.y, item.z};
        }
        call.params.put("to_key", key);
        if (at != null) {
            call.params.put("to_x", at[0]);
            call.params.put("to_y", at[1]);
            call.params.put("to_z", at[2]);
        }
    }

    private ModuleCall resolveTarget(Step step) {
        Snapshot s = snap;
        if (step.target == null) return new ModuleCall(step.module, null, null, null, null, new LinkedHashMap<>(step.params));
        if (step.target.equals(Handles.PLAYER)) {
            return new ModuleCall(step.module, Handles.PLAYER_KEY, s.playerX, s.playerY, s.playerZ, new LinkedHashMap<>(step.params));
        }
        if (anchors.get(step.target) != null) return resolveAnchor(step);
        Known item = registry.known.get(step.target);
        if (item == null) return null;
        ModuleCall call = new ModuleCall(step.module, item.key, item.x, item.y, item.z, new LinkedHashMap<>(step.params));
        // Sent to a window: she stands at it on her own side (NativeBody.walkToTarget), not on the window's own
        // square, which is the far side of half of them.
        if (step.module.equals("move_to") && item.kind.equals("D") && "window".equals(item.label)) {
            call.params.put(NativeBody.AT_WINDOW, Boolean.TRUE);
        }
        return call;
    }

    public String interruptReason(Step step) {
        Map<String, Object> rule = step.interrupt;
        Snapshot s = snap;
        if (rule == null || rule.isEmpty() || s == null) return null;
        if (rule.containsKey("zombies_within") && locatesZombies && !step.module.equals("fight") && !step.module.equals("flee")) {
            Object reachRaw = rule.get("zombies_within");
            double reach = Py.toDouble(reachRaw);
            double wanted = Py.toDouble(rule.getOrDefault("min_zombies", 1L));
            int near = 0;
            for (Entity e : Perception.seenEntities(s)) {
                if (e.kind.equals("Z") && Perception.distance(s.x, s.y, e.x, e.y) <= reach) near++;
            }
            if (near >= wanted) return near + " zombies within " + Py.num(reachRaw) + " tiles";
        }
        if (rule.containsKey("health_below") && s.health * 100 < Py.toDouble(rule.get("health_below"))) {
            return "my health fell to " + Py.f0(s.health * 100);
        }
        if (rule.containsKey("player_health_below") && s.playerInSight && s.playerHealth < Py.toDouble(rule.get("player_health_below"))) {
            return "player health fell to " + Py.f0(s.playerHealth);
        }
        return null;
    }
}
