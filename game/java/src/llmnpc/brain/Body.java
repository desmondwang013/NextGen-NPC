package llmnpc.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Body adapter interface (brain/body.py). The brain only ever talks to a body through this.
 * A body reports raw observations with engine keys, and runs modules. It decides nothing about
 * what the LLM may know: that is the interpreter's perception filter.
 */
public interface Body {
    Set<String> modules();

    default Set<String> rules() {
        return Set.of();
    }

    boolean locatesZombies();

    /** Latest observations, or null when nothing readable is available. */
    Snapshot poll();

    /** New lines from the player: {speaker, text, pointing or null}. */
    List<Chat> pollChat();

    void start(ModuleCall call);

    ModuleStatus moduleStatus();

    void say(String text);

    /** Whether the door or gate on that square is open; null when she cannot tell from where she is (door_open). */
    default Boolean doorOpen(double x, double y, double z) {
        return null;
    }

    /** A mark of hers on the player's map, with its label (Places, the "mark_map" step). */
    default void markMap(double x, double y, String label) {}

    /** Her finished line, once, for the words over her head (the say updates above stream into her chat box). */
    default void bubble(String text) {}

    /** The face her portrait shows for the line she is saying (the game's face rules may overrule it). */
    default void face(String name) {}

    /** How the player's last line made her feel: warm, neutral, hurtful, romantic or platonic (affinity). */
    default void felt(String kind) {}

    /** Her gesture, one of the player's emote wheel (wavehi, thumbsup, comehere...), and her shout (his Q). */
    default void gesture(String name) {}

    default void shout() {}

    /** He asked her along while she waited about after he turned her down, and she said yes. */
    default void join() {}

    /** The player set or changed her timetable at home (Contract.checkRoutine's line; LLMNPC_Schedule.apply). */
    default void setRoutine(String line) {}

    /** A one-off note from the body for the brain (a walk with no way through yet); null when none. */
    default String takeNote() { return null; }

    /** The step that just ended was ended by the player waking her (spoken to, or "Wake Amy up"). */
    default boolean wokenByPlayer() { return false; }

    default void close() {}

    /** A line the player typed, with the spot he right-clicked when he pointed. */
    record Chat(String speaker, String text, Map<String, Object> pointing) {}

    final class Entity {
        public String key;          // the engine reference; never shown to the LLM
        public String kind;         // B building, C container, D door, K dead body, V vehicle, O object, I item, Z zombie
        public String label;
        public double x, y, z;
        public boolean inSight = true;
        public List<String> actions = new ArrayList<>();
        public String state = "";
        public Map<String, Object> facts = new LinkedHashMap<>();

        public Entity(String key, String kind, String label, double x, double y) {
            this.key = key;
            this.kind = kind;
            this.label = label;
            this.x = x;
            this.y = y;
        }

        public Entity copy() {
            Entity e = new Entity(key, kind, label, x, y);
            e.z = z;
            e.inSight = inSight;
            e.actions = new ArrayList<>(actions);
            e.state = state;
            e.facts = new LinkedHashMap<>(facts);
            return e;
        }
    }

    record Sound(String label, double x, double y) {}

    final class Snapshot {
        public long tick;
        public boolean alive;
        public double x, y, z;
        public double health;                 // 0 to 1
        public double playerX, playerY, playerZ;
        public double playerHealth;           // 0 to 100
        public int unlocatedZombies = 0;
        public boolean fighting = false;
        public boolean defending = false;
        public String reflex = "";
        public List<String> wounds = new ArrayList<>();
        public int bandages = 0;
        public Double gameHours = null;
        public String packEvent = "";
        public String choresSaved = "";       // "<job>|<task>:<which>" when she was at her chores at the last save
        public String chores = "";            // her chores at home (LLMNPC_Routine): "<n>|running|failed|<words>"
        public String routine = "";           // her timetable at home (LLMNPC_Schedule): "rounds=on;07:00 feed;09:00 eggs:chicken"
        public String packFacts = "";         // lasting facts from her character pack (his dog's name, her father's pendant)         // "<n>:<a|r>:<hex text>": her character pack's latest event (LLMNPC_Packs.tell)
        public String date = "";              // the game's calendar date, "1993-07-15" (Lore)
        public String weather = "";
        public boolean bleeding = false;
        public String holding = "";
        public String pack = "";
        /** What she saw him do (LLMNPC_Watch), "n:kind:hex;..." newest last, each heard once: kind f a fact for her day,
         *  r something worth a word, h a habit of his worth a word. */
        public String seen = "";
        /** What he does a lot lately, one line (LLMNPC_Watch); empty: nothing yet. */
        public String habits = "";
        /** Things passed between the player and her, "n:hex;n:hex" (newest last), each heard once. */
        public String exchanges = "";
        /** In-game hours since the world began (getWorldAgeHours); -1 unknown. Memory is stamped with it. */
        public double worldHours = -1;
        public double day = -1;               // the calendar day (turns at midnight), from the day the world began
        public String place = "";
        public String playerName = "";
        public boolean playerFemale = false;   // her prompts call the player she, not he (Pronouns)
        public String playerHolding = null;   // null: this body cannot tell
        public String playerWearing = "";
        public String wearing = "";
        public double dirt;            // 0 clean to 1 filthy (blood and dirt over her body)
        public String riding = "none";  // none, walking (to a seat), entering, seated, waiting (seated, stays), exiting (NpcRide)
        public String rideWhy = "";
        public String phase = "";        // the start (2026-11-28): trapped, called, fighting, choice, waiting; "" once with him
        public String gesture = "";      // "<n>:<kind>": his latest shout or gesture she noticed (this session)
        public boolean recruited = true;  // false: a new game's Amy, trapped in her house until the player reaches her
        public String story = "";        // "<n>:rescued" / "<n>:respawn", once (the game loop, LLMNPC_Story)     // following him: why she could not get into his vehicle (no_seat, locked, could_not_reach)
        public boolean weak;           // since she was knocked out, until a rest in a bed (NpcDowned)
        public String journal = "";    // "write:<day>:<date>" time for today's entry, "ask:<n>:<what>" she may ask him for one (LLMNPC_Work)
        public String restAsk = "";    // "<n>": time to ask the player for that rest (the bridge decides when)
        public String build = "";      // "<seq>|<event>|<what>|<detail>|<left>|<held>": his build list (LLMNPC_Build)
        public String work = "";       // "<seq>|<event>|<kind>|<done>|<wanted>|<detail>": a job of the game's actions (LLMNPC_Work)
        public String leading = "";    // the animals on her rope, "ewe/cow" (the game's types)
        public boolean crowbar;        // she carries a crowbar (force_open is possible)    // her own clothes, "Riding Boots, Hoodie, ..."
        public String feeling = "";
        public String needs = "";          // the bridge's raw moodle levels, "hungry:3,thirst:2"
        public String playerLooks = "";
        public String utilities = "";
        public boolean playerInSight = true;
        public boolean playerBleeding = false;
        public String playerBusy = "";        // the game's timed action he is in (looting, reading ...), "" when free
        public String playerCond = "";        // how he is, by the game's own readings: "tired:3,panic:2" (Notice)
        public String playerDrive = "";       // the car he is in: "driver:1,kph:60,fuel:40,lights:0,dark:1"; "" on foot
        public double[] playerFacing = null;
        public String playerHover = null;
        public List<Entity> entities = new ArrayList<>();
        public List<Sound> sounds = new ArrayList<>();
        public double scanRadius = 0.0;
        public Map<String, double[]> scanRanges = new LinkedHashMap<>();   // kind -> {range, most}
        public Set<String> scanned = null;    // null: the body does not say
        public String save = "";
        public Object[] room = null;          // name, x1, y1, x2, y2, z
        public Object[] playerRoom = null;
        public double[] playerBuilding = null;
        public String playerYard = "";       // "x1:y1:x2:y2:z;..." the yard round the building he is in, by its fences
        public String homeEdit = "";         // "<n>|add|x1:y1:x2:y2:z", "<n>|remove|x:y:z": his home drawing tool
        public String homeZones = "";        // the animal zones he marked that touch HOME
        public String facing = "";
        public int bandaged = 0;
        public List<Object[]> kills = new ArrayList<>();   // (number, killer, x, y)
        public List<Object[]> care = new ArrayList<>();    // (number, doer, patient, part)
        public int playerBandaged = 0;
        public boolean asleep = false;
        public String down = "up";          // up, floor, carried, bed, gone (unconscious: no decisions)
        public String leftCooking = "";     // "<n>:<names>|<heat>|<on>": what a stopped cook of hers left on the heat
        public String cameTo = "";          // "<n>:rescued" / "<n>:abandoned", once, when they meet again

        public boolean isDown() {
            return !down.isEmpty() && !down.equals("up");
        }
        public String selfCare = "";
        public String stance = "";
        public boolean holdBack;
        public int affinity = -1;      // 0-10 from the game's affinity (2026-11-12); -1 unknown
        public String bond = "";
        public String trust = "";      // what she does at his asking now: "give/wear", "give", "" (affinity)       // "love" once the player chose romance at 7+, else friendship
    }

    final class ModuleCall {
        public String module;
        public String key;
        /** The handle she named the target by (B14, P1), for notes written to her; null when the step had none. */
        public String handle;
        public Double x, y, z;
        public Map<String, Object> params = new LinkedHashMap<>();

        public ModuleCall(String module) {
            this.module = module;
        }

        public ModuleCall(String module, String key, Double x, Double y, Double z, Map<String, Object> params) {
            this.module = module;
            this.key = key;
            this.x = x;
            this.y = y;
            this.z = z;
            if (params != null) this.params = params;
        }
    }

    final class ModuleStatus {
        public final String state;      // running | succeeded | failed
        public final String reason;
        public final Double progress;   // 0 to 1 when the module can tell
        /** Ended by itself with less than the number asked (1 of 2 trees): done, but what follows may have counted on all of it. */
        public boolean partial;

        public ModuleStatus partial(boolean is) {
            partial = is;
            return this;
        }

        public ModuleStatus(String state) {
            this(state, "", null);
        }

        public ModuleStatus(String state, String reason) {
            this(state, reason, null);
        }

        public ModuleStatus(String state, String reason, Double progress) {
            this.state = state;
            this.reason = reason == null ? "" : reason;
            this.progress = progress;
        }
    }
}
