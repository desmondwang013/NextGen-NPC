package llmnpc;

import java.util.ArrayList;
import zombie.GameTime;
import zombie.characters.CharacterStat;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoZombie;
import zombie.entity.components.fluids.FluidContainer;
import zombie.entity.components.fluids.FluidCategory;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.Food;
import zombie.inventory.types.HandWeapon;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;
import zombie.scripting.objects.MoodleType;

/**
 * Looking after herself (Phase 3, 2026-11-08): eating, drinking, sleeping, and holding her best
 * weapon. Reflexes start them when it is quiet; the brain's orders start them at once. The engine
 * does the bodily part (IsoGameCharacter.Eat and DrinkFluid, its sleeping stats and waking); this
 * class picks what, where and when, and keeps a report the brain reads ("ate=Chips").
 *
 * Without it she grew hungry and thirsty and lost health with food in her bag (2026-11-07: 18%).
 */
final class NpcCare {
    enum Job { NONE, EAT, DRINK, DRINK_TAP, SLEEP, GIVE, TAKE, WASH, REST_BED }

    // Weak after being down (NpcDowned): her "sleep" is a rest in the nearest real bed; BED_REST_HOURS
    // lying there brings her strength back (2026-11-15). The bridge lies her on it (lyingBed).
    static final double BED_REST_HOURS = 4.0;
    static final int BED_SEARCH_TILES = 25;
    static final float BED_WALK_MOST_SECONDS = 60f;
    private IsoObject restBed;
    private int bedX, bedY, bedZ;    // where restBed stood when chosen
    private double restLyingSince = -1;
    private float restWalkSeconds;
    private IsoGridSquare restSpot;
    // A night's sleep in the nearest bed (not weak): the same walk and lying down as the rest in bed, then the
    // engine's sleep once she is on it, until it wakes her (2026-11-20: healed, she slept on the floor).
    private boolean bedSleep;
    private boolean bedSleepStarted;
    static final float REST_WAKE_ZOMBIE_TILES = 3.0f;   // in bed only one beside her wakes her (walls between, 7 woke her)
    // Two stages of sleep (2026-11-16): dozing the first half hour (spoken to, she answers), then
    // fast asleep: talk gets "Zzz", and only danger close, a loud noise, his talking on and on, or
    // "Wake Amy up" wakes her. In bed, his bandaging her does not wake her, nor does slow bleeding;
    // a real drop in health does.
    static final double DEEP_SLEEP_HOURS = 0.5;
    static final float REST_WAKE_HURT = 8.0f;          // health points lost in bed, not while he treats her
    static final float LOUD_NOISE_RADIUS = 30.0f;      // a world sound carrying this far (a shout, a shot, an alarm)
    static final float LOUD_NOISE_NEAR_TILES = 20.0f;  // and made this close to her
    private float healthInBed;
    private double sleptSince = -1;
    private double wokenAt = -100;     // game hours when she was last woken (any reason)

    // Moodle levels: 2 is "Hungry" / "Thirsty", 3 is "Very Tired", 4 is "Ridiculously Tired".
    static final int HUNGRY_LEVEL = 2;
    static final int THIRSTY_LEVEL = 2;
    // With nothing to drink on her, she goes off to a tap by herself only once parched (moodle 3): at
    // "thirsty" she left for the sink too often (2026-11-14). Asked to drink, she still goes.
    static final int TAP_THIRSTY_LEVEL = 3;
    // Off to sleep by herself only near the limit (2026-12-12: at "very tired" she lay down where she stood), and
    // in a bed: the nearest on her floor; with none, on the floor only indoors (outdoors she stays up and says so).
    static final int TIRED_SLEEP_LEVEL = 4;
    static final float MIN_ORDERED_FATIGUE = 0.3f;     // ordered to sleep below this: not tired
    static final float EAT_BASE_SECONDS = 3.0f;
    static final float EAT_FULL_SECONDS = 6.0f;        // added for a whole portion
    static final float DRINK_SECONDS = 3.5f;
    static final int TAP_RANGE = 14;
    // Following, she goes for a tap only this close to her (the player standing still nearby): led to
    // a sink, she drinks without being told (2026-11-14), but she does not wander off for one.
    static final int TAP_FOLLOW_RANGE = 6;
    // A tap in another building (or outside when she is in, or in when she is out) counts as this
    // much further: on a porch, the kitchen sink 3 tiles in was ignored (2026-11-14).
    static final float OTHER_BUILDING_EXTRA_TILES = 4f;
    static final float REACH_TILES = 1.6f;   // a diagonal neighbour is 1.41 away
    static final float TAP_GIVE_UP_SECONDS = 40.0f;
    static final float GIVE_GIVE_UP_SECONDS = 25.0f;
    static final float WASH_PART_SECONDS = 1.2f;   // vanilla: 126 action ticks a part, about this long
    static final float WASH_MOST_SECONDS = 20f;
    static final float GIVE_REACH_TILES = 1.8f;
    /**
     * The most she lets the player load on her (2026-11-21): the game's last heavy-load level starts at 1.75
     * times her carry limit (MoodleStat HEAVY_LOAD). LLMNPC_Bridge.lua holds the same limit for his drags.
     */
    static final float LOAD_MOST = 1.75f;

    static boolean tooHeavy(NpcBody her, InventoryItem thing) {
        return her.getInventory().getCapacityWeight() + thing.getUnequippedWeight() > her.getMaxWeight() * LOAD_MOST;
    }
    static final float WAKE_ZOMBIE_TILES = 7.0f;
    static final float WAKE_HUNTED_TILES = 14.0f;      // one coming for her wakes her from further
    static final float WAKE_PLAYER_GONE_TILES = 10.0f; // following, and the player walked off
    static final float WAKE_HURT = 1.0f;               // health points lost asleep
    static final float CALM_BEFORE_SLEEP_SECONDS = 30.0f;
    /**
     * Woken, she stays up this long before tiredness alone lays her down again (2026-11-21: "Wake Amy up" on a
     * tired, idle her was undone the next frame by the sleep reflex). The player asleep still counts at once.
     */
    static final double AWAKE_AFTER_WOKEN_HOURS = 1.0;
    static final float EQUIP_CHECK_SECONDS = 2.0f;
    static final float PLAYER_NEAR_TILES = 4.0f;       // following: she only stops to eat with him this close
    static final float GIVE_UP_PATH_FAILURES = 3;

    private final NpcBody her;
    Job job = Job.NONE;
    private boolean reflex;          // started by her own need: the order she had resumes after
    private InventoryItem item;      // what she eats or drinks
    private IsoObject tap;
    private float seconds;
    private float tapSeconds;
    private float giveSeconds;
    // Giving or taking several (2026-11-28: "this could happen to all other items"): the words, one kind each,
    // how many of each, where she is in the list, and what has changed hands so far.
    private final java.util.List<String> handWords = new java.util.ArrayList<>();
    private final java.util.List<String> handed = new java.util.ArrayList<>();
    private int handEach = 1, handIndex = 0, handOfWord = 0;
    private boolean giveLove, giveMay, giveMayJournal;
    private boolean animating;
    private long sound;
    private boolean walking;
    private int pathFailures;
    // Taps this drink could not get to (a sink in a locked house): the next nearest is tried before
    // she gives up; the open house next door had sinks (2026-11-14).
    private final java.util.Set<IsoObject> tapsTried = new java.util.HashSet<>();
    private long tapsTriedAt;   // a minute on, an unreachable tap is worth trying again (a door may be open)
    private float healthAsleep;
    private boolean withPlayer;      // lay down because the player did: gets up when he does
    private float equipIn;
    private String report = "";      // "ate=Canned Beans", "drank=tap", "slept=6h", "woke=zombie" ...
    private String lastError = "";

    NpcCare(NpcBody her) {
        this.her = her;
    }

    boolean busy() {
        return job != Job.NONE;
    }

    boolean asleep() {
        return job == Job.SLEEP || lyingBed() != null;
    }

    /** Tests only: her rest in bed this many hours further on. */
    void shiftRestForTests(double h) {
        if (restLyingSince >= 0) restLyingSince -= h;
    }

    boolean restingInBed() {
        return job == Job.REST_BED;
    }

    /** The bed she lies resting on; null while walking to it or doing anything else. */
    IsoObject lyingBed() {
        return job == Job.REST_BED && restLyingSince >= 0 && bedStillThere() ? restBed : null;
    }

    /** The ground loaded again (he came back): the bed on the same spot is a new object; she sleeps on in it. */
    private boolean findBedAgain() {
        if (restBed == null || her.getCell() == null) return false;
        IsoGridSquare sq = her.getCell().getGridSquare(bedX, bedY, bedZ);
        if (sq == null) return false;
        for (int i = 0; i < sq.getObjects().size(); i++) {
            IsoObject o = sq.getObjects().get(i);
            if (!NpcDowned.isLyingBed(o)) continue;
            restBed = o;
            if (bedSleepStarted) her.setBed(o);
            System.out.println("[LLMNPC] care: her bed loaded again: sleeping on");
            return true;
        }
        return false;
    }

    /**
     * Her bed is still where it was. When the ground under it unloads (the player went far while she slept at
     * home), the game reuses its squares for other places: the old bed object then stood 6,000 tiles off, she was
     * put on it there, out of the world and deaf to him (2026-11-26).
     */
    private boolean bedStillThere() {
        IsoGridSquare sq = restBed == null ? null : restBed.getSquare();
        return sq != null && sq.getX() == bedX && sq.getY() == bedY && sq.getZ() == bedZ && sq.getObjects().contains(restBed);
    }

    void lyingBedFailed() {
        if (job != Job.REST_BED) return;
        // That bed given up for this session (2026-12-14: she kept trying to climb into a crib), and the next one
        // tried once, before the floor.
        if (restBed != null) failedBeds.add(bedX + "," + bedY + "," + bedZ);
        restBed = null;
        restLyingSince = -1;
        if (bedSleep) {
            IsoObject next = bedTries++ < 1 ? nearestBed() : null;
            if (next != null && !floorBeside) {
                System.out.println("[LLMNPC] care: that bed would not take her; the next one");
                toBed(next, false);
                return;
            }
            floorInstead();
            return;
        }
        end("bed_unusable", "");
    }

    /** Beds she could not get onto, this session ("x,y,z"): never chosen again. */
    private final java.util.Set<String> failedBeds = new java.util.HashSet<>();

    private boolean failedBed(IsoObject bed) {
        IsoGridSquare sq = bed == null ? null : bed.getSquare();
        return sq != null && failedBeds.contains(sq.getX() + "," + sq.getY() + "," + sq.getZ());
    }
    private int bedTries;

    /** No bed she can get to or onto: a night's sleep is on the floor where she is, as before. */
    private void floorInstead() {
        if (withHim) sleptWhere = sleptWhere.startsWith("his") ? "his_floor" : "floor";
        bedSleep = false;
        bedSleepStarted = false;
        walking = false;
        couch = null;
        her.careStopPath("resting");
        System.out.println("[LLMNPC] care: no bed to sleep in: on the floor");
        startSleep(false);
    }

    /** "sleep" while weak, or home by herself: a rest in the nearest real bed. */
    void orderRestInBed(boolean byItself) {
        if (!quietAround()) {
            end("not_safe", "");
            return;
        }
        IsoObject bed = nearestBed();
        if (bed == null) {
            end("no_bed", "");
            return;
        }
        begin(Job.REST_BED, byItself);
        floorBeside = false;
        bedSleep = false;
        bedSleepStarted = false;
        restBed = bed;
        bedX = bed.getSquare().getX();
        bedY = bed.getSquare().getY();
        bedZ = bed.getSquare().getZ();
        restLyingSince = -1;
        restWalkSeconds = 0;
        walking = false;
        report = "resting=1";
        System.out.println("[LLMNPC] care: to the bed at " + bed.getSquare().getX() + "," + bed.getSquare().getY() + " to rest");
    }

    // Bedtime with him (2026-12-10): his bed while he sleeps in it. Not shared, she never takes it (another
    // bed, else the floor); shared, the other half of a double bed, or the floor beside a single one.
    private IsoObject hisBed;
    private boolean shareHisBed;
    private boolean floorBeside;      // walking to his single bed to sleep on the floor beside it

    void setHisBed(IsoObject bed, boolean share) {
        hisBed = bed;
        shareHisBed = bed != null && share;
    }

    // Sleeping with him (2026-12-11). The game's sleep ends his day in one dark screen, so she goes to sleep the
    // same moment, put straight where she sleeps: his bed if they share it (the other half of a double, the floor
    // beside a single), else another bed in the house, else the floor (not in his room if another will do). While
    // he sleeps she stays asleep (only danger wakes her); once he is up she sleeps on a while, so he sees where she
    // slept and can wake her. Then her brain is told where she slept and how she woke (takeMorning).
    static final double SLEEP_ON_LEAST_HOURS = 0.5;
    static final double SLEEP_ON_MOST_HOURS = 1.0;
    static final int SLEEP_PLACE_TILES = 12;
    static final float GET_ON_MOST_SECONDS = 30.0f;   // lying down, not on the bed by then: the floor
    private float getOnSeconds;
    private IsoGameCharacter him;
    private boolean withHim;
    private double heUpAt = -1;
    private double sleepOnHours;
    private String sleptWhere = "";
    private String morning = "";

    /** He fell asleep near her: she sleeps now too (false: not now, a zombie about or she is down). */
    boolean sleepWithHim(IsoGameCharacter player) {
        if (!quietAround()) return false;
        boolean inHisBed = restBed != null && hisBed != null && sameBed(restBed, hisBed);
        if (asleep() && !(inHisBed && !shareHisBed)) {
            System.out.println("[LLMNPC] care: already asleep when he lay down: she stays where she is");
            holdForHim(player, sleptWhere.isEmpty() ? (job == Job.SLEEP ? (couch != null ? "couch" : "floor") : "bed") : sleptWhere);
            return true;
        }
        if (job != Job.NONE) cancel();
        if (stat(CharacterStat.FATIGUE) < MIN_ORDERED_FATIGUE + 0.05f) {
            her.getStats().set(CharacterStat.FATIGUE, MIN_ORDERED_FATIGUE + 0.05f);
        }
        IsoObject bed = theirBedNear(player, SLEEP_PLACE_TILES) ? hisBed : otherBedNear(player);
        boolean floor = bed != null && bed == hisBed && !isDouble(bed);
        IsoGridSquare spot = bed == null ? null : besideBed(bed);
        if (spot != null) {
            placeAt(spot);
            if (floor) {
                startSleep(true);
                holdForHim(player, "his_floor");
            } else {
                her.careRememberOrder();
                toBed(bed, false);
                reflex = true;
                holdForHim(player, bed == hisBed ? "his_bed" : "bed");
            }
            return true;
        }
        IsoObject sofa = couchNear(player.getCurrentSquare());
        if (sofa != null && lieOnCouch(sofa, null)) {
            her.careStopKeep();
            startSleep(true);
            holdForHim(player, "couch");
            return true;
        }
        System.out.println("[LLMNPC] care: no bed for her tonight (" + (bed == null ? "none free near him" : "no free square beside the bed at "
            + bed.getSquare().getX() + "," + bed.getSquare().getY()) + "): the floor");
        IsoGridSquare floorSpot = floorNear(player);
        if (floorSpot != null) placeAt(floorSpot);
        startSleep(true);
        holdForHim(player, "floor");
        return true;
    }

    private void holdForHim(IsoGameCharacter player, String where) {
        him = player;
        withHim = true;
        heUpAt = -1;
        sleepOnHours = SLEEP_ON_LEAST_HOURS + Math.random() * (SLEEP_ON_MOST_HOURS - SLEEP_ON_LEAST_HOURS);
        sleptWhere = where;
        System.out.println("[LLMNPC] care: asleep with him (" + where + ")");
    }

    /** Asleep for him: true while she sleeps on (he is asleep, or got up only a little while ago). */
    private boolean sleepOn() {
        if (!withHim) return false;
        if (him == null || him.isDead()) return false;
        if (him.isAsleep()) {
            heUpAt = -1;
            return true;
        }
        double now = NpcDowned.hours();
        if (heUpAt < 0) heUpAt = now;
        return now - heUpAt < sleepOnHours;
    }

    /** The engine woke her before her time: back to sleep, set to wake much later (sleepOn decides). */
    private void sleepAgain() {
        float at = GameTime.getInstance().getTimeOfDay() + 4.0f;
        her.setForceWakeUpTime(at >= 24 ? at - 24 : at);
        her.setAsleep(true);
    }

    /** Woken after a night with him: what her brain is told (Lua passes it on). Danger is told the usual way. */
    private void morningAfter(String why) {
        if (!withHim) return;
        withHim = false;
        him = null;
        if (why.equals("zombie") || why.equals("noise") || why.equals("hurt") || why.equals("order") || why.equals("bed_gone")) return;
        String where = switch (sleptWhere) {
            case "his_bed" -> "in his bed, next to where he slept";
            case "his_floor" -> "on the floor beside his bed (his bed is a single)";
            case "bed" -> "in a bed of your own, not his";
            case "couch" -> "on the couch (there was no other bed for you)";
            default -> "on the floor (there was no other bed for you)";
        };
        String how = switch (why) {
            case "shaken" -> "He just woke you up: nothing is wrong, it is only morning and he is up before you. You are groggy, "
                + "and you wake up " + where + ", where you slept the night";
            case "player" -> "His talking woke you, " + where + ", where you slept the night";
            default -> "You woke up on your own " + where + ", where you slept the night; he got up a while ago and is about";
        };
        morning = why + "|" + how;
    }

    /** The note for her brain after a night with him, once ("" if none): "why|words". */
    String takeMorning() {
        String out = morning;
        morning = "";
        return out;
    }

    private void placeAt(IsoGridSquare spot) {
        float x = spot.getX() + 0.5f, y = spot.getY() + 0.5f, z = spot.getZ();
        her.careStopKeep();     // her order's result stays: she takes it up again when she wakes
        her.setX(x);
        her.setLastX(x);
        her.setY(y);
        her.setLastY(y);
        her.setZ(z);
        her.setLastZ(z);
    }

    /** A free square beside a bed (any of its squares), in its room. */
    private IsoGridSquare besideBed(IsoObject bed) {
        IsoGridSquare at = bed.getSquare();
        int[] o = bedOrigin(bed);
        var sprite = bed.getSprite();
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        int w = grid == null ? 1 : grid.getWidth(), h = grid == null ? 1 : grid.getHeight();
        for (int bx = o[0]; bx < o[0] + w; bx++) {
            for (int by = o[1]; by < o[1] + h; by++) {
                IsoGridSquare part = her.getCell().getGridSquare(bx, by, o[2]);
                if (part == null) continue;
                for (int dx = -1; dx <= 1; dx++) {
                    for (int dy = -1; dy <= 1; dy++) {
                        if (dx == 0 && dy == 0) continue;
                        IsoGridSquare spot = her.getCell().getGridSquare(bx + dx, by + dy, o[2]);
                        if (spot != null && spot.isFree(false) && spot.getRoom() == at.getRoom() && !part.isBlockedTo(spot)) return spot;
                    }
                }
            }
        }
        return null;
    }

    /** A real bed near him that is not his (unless shared) and nobody is in, in his building if he is in one. */
    private IsoObject otherBedNear(IsoGameCharacter player) {
        IsoGridSquare from = player.getCurrentSquare();
        if (from == null) return null;
        var building = from.getBuilding();
        IsoObject best = null;
        float bestGap = Float.MAX_VALUE;
        for (int z = Math.max(0, from.getZ() - 1); z <= from.getZ() + 1; z++) {
            for (int dx = -SLEEP_PLACE_TILES; dx <= SLEEP_PLACE_TILES; dx++) {
                for (int dy = -SLEEP_PLACE_TILES; dy <= SLEEP_PLACE_TILES; dy++) {
                    IsoGridSquare sq = her.getCell().getGridSquare(from.getX() + dx, from.getY() + dy, z);
                    if (sq == null || (building != null && sq.getBuilding() != building)) continue;
                    var objects = sq.getObjects();
                    for (int i = 0; i < objects.size(); i++) {
                        IsoObject o = objects.get(i);
                        if (!NpcDowned.isLyingBed(o) || failedBed(o)) continue;
                        if (hisBed != null && sameBed(o, hisBed)) continue;
                        if (player.getBed() != null && sameBed(o, player.getBed())) continue;
                        float gap = Math.abs(dx) + Math.abs(dy) + 6 * Math.abs(z - from.getZ());
                        if (gap < bestGap) {
                            bestGap = gap;
                            best = o;
                        }
                    }
                }
            }
        }
        return best;
    }

    /** Floor to sleep on near him, indoors in his building: in his room if it has a free square, else the nearest room. */
    private IsoGridSquare floorNear(IsoGameCharacter player) {
        IsoGridSquare from = player.getCurrentSquare();
        if (from == null) return null;
        var building = from.getBuilding();
        if (building == null) return null;
        IsoGridSquare best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -SLEEP_PLACE_TILES; dx <= SLEEP_PLACE_TILES; dx++) {
            for (int dy = -SLEEP_PLACE_TILES; dy <= SLEEP_PLACE_TILES; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(from.getX() + dx, from.getY() + dy, from.getZ());
                if (sq == null || sq.getBuilding() != building || sq.getRoom() == null || !sq.isFree(false)) continue;
                if (sq.getProperties() != null && sq.getProperties().has(IsoFlagType.bed)) continue;
                float gap = Math.abs(dx) + Math.abs(dy);
                // His room first (2026-12-16: put in the bathroom next door, "it doesn't need to be so strict"),
                // a step or two off him, not right on him and not in a doorway.
                if (sq.getRoom() != from.getRoom()) gap += 100;
                else if (gap < 2) gap += 50;
                if (NpcBody.hasPortalOn(sq)) gap += 30;
                if (gap < bestGap) {
                    bestGap = gap;
                    best = sq;
                }
            }
        }
        return best;
    }

    /** She is going to, or lying in, his bed with him. */
    boolean sharingHisBed() {
        return shareHisBed && hisBed != null && restBed != null && sameBed(restBed, hisBed) && !floorBeside;
    }

    /** The square a bed's sprite grid starts at: both halves of one bed give the same. */
    static int[] bedOrigin(IsoObject o) {
        IsoGridSquare sq = o.getSquare();
        var sprite = o.getSprite();
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        int x = sq.getX(), y = sq.getY();
        if (grid != null) {
            x -= grid.getSpriteGridPosX(sprite);
            y -= grid.getSpriteGridPosY(sprite);
        }
        return new int[] { x, y, sq.getZ() };
    }

    static boolean sameBed(IsoObject a, IsoObject b) {
        if (a == null || b == null || a.getSquare() == null || b.getSquare() == null) return false;
        return java.util.Arrays.equals(bedOrigin(a), bedOrigin(b));
    }

    /** Two wide (a double bed): room for two. */
    static boolean isDouble(IsoObject o) {
        var sprite = o.getSprite();
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        return grid != null && grid.getWidth() >= 2 && grid.getHeight() >= 2;
    }

    /** For tests: where her walk to bed stands. */
    String bedDebug() {
        IsoGridSquare at = restBed == null ? null : restBed.getSquare();
        IsoGridSquare mine = her.getCurrentSquare();
        return "job=" + job + " lying=" + restLyingSince + " floorBeside=" + floorBeside + " walking=" + walking
            + " careWalking=" + her.careWalking() + " walked=" + restWalkSeconds + " still=" + (restBed != null && bedStillThere())
            + " bed=" + (at == null ? "-" : at.getX() + "," + at.getY() + " room=" + at.getRoom())
            + " me=" + (mine == null ? "-" : mine.getX() + "," + mine.getY() + " room=" + mine.getRoom());
    }

    /** Her floor first; with no bed there, the other floors of the building she is in (2026-12-13: the beds of a
     *  two-storey house are upstairs, and she slept on the floor downstairs). The pathfinder takes the stairs. */
    private IsoObject nearestBed() {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return null;
        IsoObject best = nearestBed(mine, mine.getZ(), false);
        if (best != null) return best;
        // Outdoors the other floors were never looked at (2026-12-28: sent HOME, whose middle was the yard, with every
        // bed upstairs, she slept on the grass). Outdoors any building's other floors count; indoors only her own's.
        boolean outdoors = mine.getBuilding() == null;
        for (int z : new int[] { mine.getZ() + 1, mine.getZ() - 1, mine.getZ() + 2 }) {
            if (z < 0) continue;
            best = nearestBed(mine, z, !outdoors);
            if (best != null) return best;
        }
        return null;
    }

    private IsoObject nearestBed(IsoGridSquare mine, int z, boolean sameBuilding) {
        IsoObject best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -BED_SEARCH_TILES; dx <= BED_SEARCH_TILES; dx++) {
            for (int dy = -BED_SEARCH_TILES; dy <= BED_SEARCH_TILES; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, z);
                if (sq == null || (sameBuilding && sq.getBuilding() != mine.getBuilding())) continue;
                var objects = sq.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject o = objects.get(i);
                    if (!NpcDowned.isLyingBed(o)) continue;
                    if (failedBeds.contains(sq.getX() + "," + sq.getY() + "," + sq.getZ())) continue;
                    if (hisBed != null && !shareHisBed && sameBed(o, hisBed)) continue;   // his, not hers (yet)
                    float gap = gapTo(sq);
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = o;
                    }
                }
            }
        }
        return best;
    }

    private void steerRestBed() {
        if (!bedStillThere() && !findBedAgain()) {
            if (restLyingSince >= 0) {
                System.out.println("[LLMNPC] care: her bed is gone from under her (unloaded): up");
                restBed = null;
                restSpot = null;     // reused too: no step off onto it
                outOfBed("bed_gone", false);
            } else {
                end("no_bed", "");
            }
            return;
        }
        if (restLyingSince < 0) {
            IsoGridSquare at = restBed.getSquare();
            IsoGridSquare mine = her.getCurrentSquare();
            // In the bed's own room: from the hallway 2 tiles off, through the wall, she lay down and was put
            // back in the hallway when she got up (2026-11-15: "teleports outside the bedroom").
            boolean beside = mine != null && Math.abs(mine.getX() - at.getX()) <= 2 && Math.abs(mine.getY() - at.getY()) <= 2
                && mine.getZ() == at.getZ() && mine.getRoom() == at.getRoom();
            if (!beside) {
                if ((restWalkSeconds += her.careFrameSeconds()) > BED_WALK_MOST_SECONDS) {
                    if (bedSleep) floorInstead();
                    else end("bed_unreachable", "");
                    return;
                }
                if (!walking && !her.careWalking()) {
                    IsoGridSquare spot = besideTap(at);
                    if (spot == null) {
                        if (bedSleep) floorInstead();
                        else end("bed_unreachable", "");
                        return;
                    }
                    walking = true;
                    her.careWalkTo(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ(), "resting");
                }
                return;
            }
            if (walking || her.careWalking()) {
                walking = false;
                her.careStopPath("resting");
            }
            if (floorBeside) {
                floorBeside = false;
                bedSleep = false;
                bedSleepStarted = false;
                IsoObject sofa = couch != null && couch == restBed ? couch : null;
                restBed = null;
                couch = null;
                if (sofa == null) System.out.println("[LLMNPC] care: on the floor beside his bed");
                else if (!lieOnCouch(sofa, mine)) System.out.println("[LLMNPC] care: the couch is taken: on the floor beside it");
                boolean byItself = reflex;   // tired on her own, she takes her order up again when she wakes
                startSleep(false);
                reflex = byItself;
                return;
            }
            restSpot = mine;
            restLyingSince = NpcDowned.hours();
            healthInBed = her.getHealth() * 100f;
            System.out.println("[LLMNPC] care: lying down to rest");
            return;
        }
        if (zombieAtBed() != null) {
            outOfBed("zombie", false);
        } else if (bedSleep) {
            steerBedSleep();
        } else if (NpcDowned.hours() - restLyingSince >= BED_REST_HOURS) {
            outOfBed("rested", true);
        }
    }

    /** In bed, a zombie right beside her, or one coming for her. */
    private IsoZombie zombieAtBed() {
        for (IsoZombie zombie : her.getCell().getZombieList()) {
            if (zombie.isDead() || OtherNpcs.is(zombie) || Math.abs(zombie.getZ() - her.getZ()) > 0.75f) continue;
            float gap = her.DistTo(zombie);
            if (gap <= REST_WAKE_ZOMBIE_TILES || (gap <= WAKE_HUNTED_TILES && zombie.getTarget() == her)) return zombie;
        }
        return null;
    }

    /** On the bed now (the bridge got her onto it): the engine's sleep, for as long as she needs; it wakes her. */
    private void steerBedSleep() {
        if (!bedSleepStarted) {
            if (!her.isOnBed() || !her.getVariableBoolean("OnBedStarted")) {
                // Asleep standing by the bed after a night with him (2026-12-11, once): never onto it, the floor.
                if ((getOnSeconds += her.careFrameSeconds()) > GET_ON_MOST_SECONDS) {
                    System.out.println("[LLMNPC] care: never got onto the bed: the floor instead");
                    lyingBedFailed();
                }
                return;
            }
            bedSleepStarted = true;
            float fatigue = stat(CharacterStat.FATIGUE);
            float hours = Math.max(3.0f, Math.min(12.0f, fatigue * 11.5f + 1.0f));
            float wakeAt = GameTime.getInstance().getTimeOfDay() + hours;
            her.setBed(restBed);
            her.setBedType("goodBed");
            her.setForceWakeUpTime(wakeAt >= 24 ? wakeAt - 24 : wakeAt);
            her.setAsleepTime(0.0f);
            her.setAsleep(true);
            sleptSince = NpcDowned.hours();
            report = "sleeping=1";
            System.out.println("[LLMNPC] asleep in bed, fatigue " + String.format("%.2f", fatigue) + ", wakes by " + wakeAt);
        } else if (withHim) {
            if (!sleepOn()) outOfBed("after_him", true);
            else if (!her.isAsleep()) sleepAgain();
        } else if (!her.isAsleep()) {
            outOfBed("rested", true);           // the engine woke her: rested, or the hour it set came
        }
    }

    private void outOfBed(String why, boolean rested) {
        morningAfter(why);
        boolean wasLying = restLyingSince >= 0;
        boolean slept = bedSleep;
        float sleptHours = her.getAsleepTime();
        if (bedSleep) {
            her.setForceWakeUpTime(-1.0f);
            her.setAsleep(false);
            her.setBed(null);
            bedSleep = false;
            bedSleepStarted = false;
        }
        IsoGridSquare off = wasLying ? offBedSpot() : null;
        restBed = null;
        restLyingSince = -1;
        if (wasLying) {
            her.setVariable("OnBedAnim", "Awake");
            her.setVariable("forceGetUp", true);
            if (off != null) her.stepOffBedTo(off);
        }
        if (rested) her.downRecovered();     // a full sleep in a bed brings her strength back too
        else wokenAt = NpcDowned.hours();    // got up by a noise or a hurt: no nap on the floor the next moment
        if (slept && rested) {
            end("slept", "slept=" + String.format(java.util.Locale.ROOT, "%.1fh", sleptHours));
            return;
        }
        end(rested ? "rested" : "woke", rested ? "rested=bed" : "woke=" + why);
    }

    /** Where she steps off the bed: a free square beside it in its own room, nearest where she got in. */
    private IsoGridSquare offBedSpot() {
        IsoGridSquare at = restBed == null ? null : restBed.getSquare();
        if (at == null) return restSpot;
        IsoGridSquare near = restSpot != null && restSpot.getRoom() == at.getRoom() ? restSpot : at;
        IsoGridSquare best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(at.getX() + dx, at.getY() + dy, at.getZ());
                if (sq == null || sq.getRoom() != at.getRoom() || !sq.isFree(false) || hasBed(sq)) continue;
                float gap = (float) Math.hypot(sq.getX() - near.getX(), sq.getY() - near.getY());
                if (gap < bestGap) {
                    bestGap = gap;
                    best = sq;
                }
            }
        }
        return best != null ? best : restSpot;
    }

    private static boolean hasBed(IsoGridSquare sq) {
        var objects = sq.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            if (NpcDowned.isRealBed(objects.get(i))) return true;
        }
        return false;
    }

    String report() {
        return report;
    }

    // ---------------------------------------------------------------- orders

    /** "eat [words]": the named food, or the best she has. */
    void orderEat(String words) {
        InventoryItem food = words.isBlank() ? bestFood(false) : named(words, true);
        if (food == null) {
            end(words.isBlank() ? "no_food" : "no_such_item", "");
            return;
        }
        if (words.isBlank() && level(MoodleType.HUNGRY) == 0 && stat(CharacterStat.HUNGER) < 0.08f) {
            end("not_hungry", "");
            return;
        }
        startEat(food, false);
    }

    /** "drink [words]": the named drink she carries, else (words or none) what she carries, else
     * the nearest tap or sink: "drink sink" means the sink she sees, not an item called sink. */
    void orderDrink(String words) {
        if (System.currentTimeMillis() - tapsTriedAt > 60_000) tapsTried.clear();
        if (!words.isBlank()) {
            InventoryItem drink = named(words, false);
            if (drink != null) {
                startDrink(drink, false);
                return;
            }
            IsoObject water = nearestTap(TAP_RANGE);
            if (water != null) {
                startTap(water, false);
            } else {
                end("no_drink", "");   // the reason is no water she can get to, not a missing item
            }
            return;
        }
        if (stat(CharacterStat.THIRST) < 0.06f) {
            end("not_thirsty", "");
            return;
        }
        InventoryItem drink = bestDrink();
        if (drink != null) {
            startDrink(drink, false);
            return;
        }
        IsoObject water = nearestTap(TAP_RANGE);
        if (water == null) {
            end("no_drink", "");
        } else {
            startTap(water, false);
        }
    }

    /**
     * "give <words>": hand that thing to the player, walking to him first. When she says yes she does
     * it (2026-11-14: she said "here you go", then the loot window's affinity roll refused him
     * twice); that roll stays for things taken from her by hand. Clothes she is wearing go only in
     * love mode (rule); a worn bag is not clothes.
     */
    void orderGive(String words, boolean love, boolean may, boolean mayJournal, int each) {
        startHanding(words, each);
        giveLove = love;
        giveMay = may;
        giveMayJournal = mayJournal;
        String first = handWords.isEmpty() ? "" : handWords.get(0);
        InventoryItem thing = first.isEmpty() ? null : named(first, false);
        if (thing != null) handOfWord = 1;
        else if (handWords.size() > 1) thing = nextGive();
        if (thing == null) {
            end("no_such_item", "");
            return;
        }
        if (!may && NpcHands.isKeepsake(thing)) {
            end("give_not_yet", "");   // a keepsake of hers, and she does not know him well enough (LLMNPC_Affinity.GIVE_FROM)
            return;
        }
        // Her journal (one she has written in): private until LLMNPC_Affinity.JOURNAL_FROM (2026-11-26).
        if (!mayJournal && thing.hasModData() && thing.getModData().rawget("llmnpcJournal") != null) {
            end("journal_private", "");
            return;
        }
        boolean worn = her.getWornItems().contains(thing);
        if (worn && !(thing instanceof zombie.inventory.types.InventoryContainer) && !love) {
            end("give_refused", "");
            return;
        }
        begin(Job.GIVE, false);
        item = thing;
        giveSeconds = 0;
        pathFailures = 0;
        her.careStopPath("giving");
    }

    private void steerGive() {
        zombie.characters.IsoPlayer player = zombie.characters.IsoPlayer.players[0];   // never getInstance(): her, in her update
        if (player == null || player == her || player.isDead()) {
            end("give_unreachable", "");
            return;
        }
        if (item == null || !her.getInventory().containsRecursive(item)) {
            end("no_such_item", "");
            return;
        }
        if ((giveSeconds += her.careFrameSeconds()) > GIVE_GIVE_UP_SECONDS) {
            end("give_unreachable", "");
            return;
        }
        if (her.DistTo(player) > GIVE_REACH_TILES || (int) her.getZ() != (int) player.getZ()) {
            if (!walking && !her.careWalking()) {
                walking = true;
                her.careWalkTo(player.getX(), player.getY(), player.getZ(), "giving");
            }
            return;
        }
        if (walking || her.careWalking()) {
            walking = false;
            her.careStopPath("giving");
        }
        her.faceThisObject(player);
        InventoryItem thing = item;
        if (her.getWornItems().contains(thing)) {
            her.removeWornItem(thing);
            her.onWornItemsChanged();
            her.resetModelNextFrame();
        }
        if (her.isEquipped(thing)) her.removeFromHands(thing);
        zombie.inventory.ItemContainer from = thing.getContainer();
        if (from != null) {
            from.DoRemoveItem(thing);
            from.setDrawDirty(true);
        }
        player.getInventory().AddItem(thing);
        handed.add(thing.getDisplayName());
        // A live animal goes into his arms, as when he picks one up himself (2026-11-26: a rabbit from her trap
        // landed loose in his bag).
        if (thing instanceof zombie.inventory.types.AnimalInventoryItem) {
            player.setPrimaryHandItem(thing);
            player.setSecondaryHandItem(thing);
            player.resetEquippedHandsModels();
        }
        player.getInventory().setDrawDirty(true);
        InventoryItem next = nextGive();
        if (next != null) {   // the next one, standing by him already
            item = next;
            giveSeconds = 0;
            return;
        }
        end("given", "gave=" + handedWords());
    }

    private void startHanding(String words, int each) {
        handWords.clear();
        for (String w : words.split(",")) if (!w.isBlank()) handWords.add(w.trim());
        handEach = Math.max(1, Math.min(20, each));
        handIndex = 0;
        handOfWord = 0;
        handed.clear();
    }

    /** "Rag x2/Apple": what changed hands, each kind once with how many. */
    private String handedWords() {
        java.util.Map<String, Integer> count = new java.util.LinkedHashMap<>();
        for (String n : handed) count.merge(n, 1, Integer::sum);
        java.util.List<String> parts = new java.util.ArrayList<>();
        count.forEach((n, c) -> parts.add(c == 1 ? n : n + " x" + c));
        return String.join("/", parts);
    }

    /** The next thing of hers to hand him: more of the same kind up to the count, then the next word's. */
    private InventoryItem nextGive() {
        while (handIndex < handWords.size()) {
            if (handOfWord < handEach) {
                InventoryItem c = giveable(handWords.get(handIndex));
                if (c != null) {
                    handOfWord++;
                    return c;
                }
            }
            handIndex++;
            handOfWord = 0;
        }
        return null;
    }

    /** As named(), skipping what she may not give: a keepsake while she does not trust him yet, her private journal,
     *  clothes she wears (a bag goes) unless in love. */
    private InventoryItem giveable(String words) {
        String w = NpcHands.bareName(words);
        InventoryItem loose = null;
        for (InventoryItem c : her.careItems()) {
            if (!giveMay && NpcHands.isKeepsake(c)) continue;
            if (!giveMayJournal && c.hasModData() && c.getModData().rawget("llmnpcJournal") != null) continue;
            if (her.getWornItems().contains(c) && !(c instanceof zombie.inventory.types.InventoryContainer) && !giveLove) continue;
            String name = c.getDisplayName().toLowerCase();
            String type = c.getType().toLowerCase();
            if (name.equals(w) || type.equals(w)) return c;
            if (loose == null && (name.contains(w) || type.contains(w.replace(" ", "")))) loose = c;
        }
        return loose;
    }

    /** The next thing of his to take, as nextGive(); never what he wears. */
    private InventoryItem nextTake() {
        zombie.characters.IsoPlayer player = zombie.characters.IsoPlayer.players[0];
        while (player != null && handIndex < handWords.size()) {
            if (handOfWord < handEach) {
                InventoryItem c = hisNamed(handWords.get(handIndex), -1, true);
                if (c != null) {
                    handOfWord++;
                    return c;
                }
            }
            handIndex++;
            handOfWord = 0;
        }
        return null;
    }

    /**
     * "take": the thing he carries that the words name (the one he right-clicked in his inventory, by its id, when
     * it matches), into her things to carry for him: still his, as when he puts it there himself (2026-11-20:
     * "take this" from his inventory). She walks over to him first. Not what he wears. Result: taking, then taken;
     * or take_no_item, take_worn, take_no_room, take_too_heavy, take_unreachable.
     */
    void orderTake(String words, int id, int each) {
        startHanding(words, each);
        String first = handWords.isEmpty() ? "" : handWords.get(0);
        // What he carries first, never what he wears (2026-12-20: "take all my bandages and rags" stopped at a
        // thing he had on, and the rags were never looked for).
        InventoryItem thing = first.isEmpty() ? null : hisNamed(first, id, true);
        if (thing != null) handOfWord = 1;
        else if (handWords.size() > 1) thing = nextTake();
        if (thing == null) {
            end(!first.isEmpty() && hisNamed(first, id, false) != null ? "take_worn" : "take_no_item", "");
            return;
        }
        begin(Job.TAKE, false);
        item = thing;
        giveSeconds = 0;
        pathFailures = 0;
        her.careStopPath("taking");
    }

    private InventoryItem hisNamed(String words, int id, boolean notWorn) {
        zombie.characters.IsoPlayer player = zombie.characters.IsoPlayer.players[0];
        if (player == null || player == her) return null;
        String w = NpcHands.bareName(words);
        InventoryItem loose = null;
        java.util.List<InventoryItem> all = player.getInventory().getAllRecurse(i -> true);
        for (int k = 0; k < all.size(); k++) {
            InventoryItem candidate = all.get(k);
            if (notWorn && player.getWornItems().contains(candidate)) continue;
            String name = candidate.getDisplayName().toLowerCase();
            String type = candidate.getType().toLowerCase();
            boolean named = w.isEmpty() || name.equals(w) || type.equals(w) || name.contains(w) || type.contains(w.replace(" ", ""));
            if (id >= 0 && candidate.getID() == id && named) return candidate;
            if (loose == null && !w.isEmpty() && named) loose = candidate;
        }
        return loose;
    }

    private void steerTake() {
        zombie.characters.IsoPlayer player = zombie.characters.IsoPlayer.players[0];
        if (player == null || player == her || player.isDead()) {
            end("take_unreachable", "");
            return;
        }
        if (item == null || !player.getInventory().containsRecursive(item)) {
            end("take_no_item", "");
            return;
        }
        if (tooHeavy(her, item)) {   // said at once, before she walks over for it
            end("take_too_heavy", "");
            return;
        }
        if ((giveSeconds += her.careFrameSeconds()) > GIVE_GIVE_UP_SECONDS) {
            end("take_unreachable", "");
            return;
        }
        if (her.DistTo(player) > GIVE_REACH_TILES || (int) her.getZ() != (int) player.getZ()) {
            if (!walking && !her.careWalking()) {
                walking = true;
                her.careWalkTo(player.getX(), player.getY(), player.getZ(), "taking");
            }
            return;
        }
        if (walking || her.careWalking()) {
            walking = false;
            her.careStopPath("taking");
        }
        her.faceThisObject(player);
        InventoryItem thing = item;
        if (player.getWornItems().contains(thing)) {
            end("take_worn", "");
            return;
        }
        if (!her.getInventory().hasRoomFor(her, thing)) {
            if (!handed.isEmpty()) end("taken", "took=" + handedWords() + ",rest=no_room");
            else end("take_no_room", "");
            return;
        }
        if (tooHeavy(her, thing)) {
            if (!handed.isEmpty()) end("taken", "took=" + handedWords() + ",rest=too_heavy");
            else end("take_too_heavy", "");
            return;
        }
        if (player.isEquipped(thing)) player.removeFromHands(thing);
        zombie.inventory.ItemContainer from = thing.getContainer();
        if (from != null) {
            from.DoRemoveItem(thing);
            from.setDrawDirty(true);
        }
        her.getInventory().AddItem(thing);
        her.getInventory().setDrawDirty(true);
        handed.add(thing.getDisplayName());
        InventoryItem next = nextTake();
        if (next != null) {
            item = next;
            giveSeconds = 0;
            return;
        }
        end("taken", "took=" + handedWords());
    }

    /**
     * "wash": at the nearest tap or sink she can get to, blood and dirt off every part, a unit of water
     * each (vanilla ISWashYourself). Only ever ordered: she asks the player first when filthy, never
     * washes on her own, so no water goes late in the game without his say (2026-11-14).
     */
    void orderWash() {
        if (dirtyParts() == 0) {
            end("not_dirty", "");
            return;
        }
        if (System.currentTimeMillis() - tapsTriedAt > 60_000) tapsTried.clear();
        IsoObject water = nearestTap(TAP_RANGE);
        if (water == null) {
            end("no_water", "");
            return;
        }
        begin(Job.WASH, false);
        tap = water;
        tapSeconds = 0;
        pathFailures = 0;
        seconds = Math.min(WASH_MOST_SECONDS, WASH_PART_SECONDS * Math.max(1, Math.min(dirtyParts(), (int) water.getFluidAmount())));
        her.careStopPath("washing");
    }

    /** Body parts with any blood or dirt on them (what a wash would use water for). */
    int dirtyParts() {
        var visual = her.getHumanVisual();
        int parts = 0;
        for (int i = 0; i < zombie.characterTextures.BloodBodyPartType.MAX.index(); i++) {
            var part = zombie.characterTextures.BloodBodyPartType.FromIndex(i);
            if (visual.getBlood(part) + visual.getDirt(part) > 0) parts++;
        }
        return parts;
    }

    /** 0 clean to 1 filthy: the share of her body parts with blood or dirt, weighted by how much. */
    float dirtiness() {
        var visual = her.getHumanVisual();
        int n = zombie.characterTextures.BloodBodyPartType.MAX.index();
        float total = 0;
        for (int i = 0; i < n; i++) {
            var part = zombie.characterTextures.BloodBodyPartType.FromIndex(i);
            total += Math.min(1f, visual.getBlood(part) + visual.getDirt(part));
        }
        return n == 0 ? 0 : total / n;
    }

    private void washAtTap() {
        var visual = her.getHumanVisual();
        int used = 0;
        for (int i = 0; i < zombie.characterTextures.BloodBodyPartType.MAX.index(); i++) {
            var part = zombie.characterTextures.BloodBodyPartType.FromIndex(i);
            if (visual.getBlood(part) + visual.getDirt(part) <= 0) continue;
            if (used >= tap.getFluidAmount()) break;
            visual.setBlood(part, 0);
            visual.setDirt(part, 0);
            used++;
        }
        if (used > 0) tap.useFluid(used);
        her.resetModelNextFrame();
        end("washed", "washed=" + used);
    }

    /** "sleep": sleeps where she is, on the floor, until rested or woken. */
    void orderSleep() {
        if (stat(CharacterStat.FATIGUE) < MIN_ORDERED_FATIGUE) {
            end("not_tired", "");
            return;
        }
        if (!quietAround()) {
            end("not_safe", "");
            return;
        }
        if (theirBedNear(her, BED_SEARCH_TILES)) {   // his bed is theirs: there, however asked for
            toBed(hisBed, !isDouble(hisBed));
            return;
        }
        IsoObject bed = nearestBed();
        bedTries = 0;
        if (bed == null) {
            logBedsAround("sleep ordered, no bed chosen");
            if (toCouch()) return;
            // Asked to, she still sleeps on the ground outdoors when nothing better is in reach (a camp in the woods).
            // In a yard the beds upstairs are now found from outside (nearestBed), so it is no longer the lawn there.
            startSleep(false);
            return;
        }
        toBed(bed, false);
    }

    /**
     * Diagnostics (2026-12-28): every bed-flagged thing near her and why it is or is not one she would take, so a
     * night on the floor with a free bed in the house can be told apart in console.txt.
     */
    private void logBedsAround(String why) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return;
        StringBuilder out = new StringBuilder();
        int shown = 0;
        for (int z = Math.max(0, mine.getZ() - 1); z <= mine.getZ() + 2 && shown < 12; z++) {
            for (int dx = -BED_SEARCH_TILES; dx <= BED_SEARCH_TILES && shown < 12; dx++) {
                for (int dy = -BED_SEARCH_TILES; dy <= BED_SEARCH_TILES && shown < 12; dy++) {
                    IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, z);
                    if (sq == null) continue;
                    var objects = sq.getObjects();
                    for (int i = 0; i < objects.size() && shown < 12; i++) {
                        IsoObject o = objects.get(i);
                        if (o.getProperties() == null || !o.getProperties().has(IsoFlagType.bed)) continue;
                        String verdict;
                        if (isCouch(o)) verdict = failedBed(o) ? "couch, failed" : couchFree(o) ? "couch" : "couch, taken";
                        else if (!NpcDowned.isRealBed(o)) verdict = "not a real bed";
                        else if (!NpcDowned.isLyingBed(o)) verdict = "bed, other half missing";
                        else if (failedBed(o)) verdict = "bed, failed this session";
                        else if (hisBed != null && sameBed(o, hisBed)) verdict = shareHisBed ? "his bed, shared" : "his bed, not hers";
                        else verdict = "bed, ok";
                        out.append(out.length() > 0 ? "; " : "").append(sq.getX()).append(',').append(sq.getY()).append(',').append(z)
                            .append(' ').append(o.getSprite() == null ? "?" : o.getSprite().getName()).append(" = ").append(verdict)
                            .append(sq.getBuilding() == null ? " (outdoors)" : sq.getBuilding() == mine.getBuilding() ? "" : " (other building)");
                        shown++;
                    }
                }
            }
        }
        System.out.println("[LLMNPC] care: beds around (" + why + ", she is at " + mine.getX() + "," + mine.getY() + "," + mine.getZ()
            + (mine.getBuilding() == null ? " outdoors" : "") + "): " + (out.length() == 0 ? "none" : out));
    }

    /**
     * His bed is theirs and within reach of that one: no farther than any other bed she would look for. Told "crash
     * here" a street from home she set off for his bed 45 tiles away, and with him asleep elsewhere she would have
     * been put beside it (test save, 2026-12-16).
     */
    private boolean theirBedNear(IsoGameCharacter who, int tiles) {
        if (hisBed == null || !shareHisBed || failedBed(hisBed)) return false;
        IsoGridSquare sq = hisBed.getSquare();
        return sq != null && who != null && Math.abs(sq.getX() + 0.5f - who.getX()) <= tiles
            && Math.abs(sq.getY() + 0.5f - who.getY()) <= tiles && Math.abs(sq.getZ() - who.getZ()) <= 2;
    }

    // ------------------------------------------------------------- a couch to sleep on
    // No bed free, she lies on a sofa or bench before she takes the floor (2026-12-16: "the benches went
    // unused"). The game only lets a character sit on one and its lie-down needs a real bed, so she is put on the
    // seat in her own lying pose: no game action that can fail half way, and it is drawn on the cushions as it is.
    private IsoObject couch;            // the one she walks to or lies on
    private IsoGridSquare couchFrom;    // the free square she got on from: she stands there again when she wakes
    private float couchX, couchY;       // where she lies on it
    private zombie.iso.IsoDirections couchDir;
    static final float COUCH_FRONT = 0.3f, COUCH_HEAD = 0.4f;   // off the middle: to the seat's front, to her head's end

    /** A sofa or bench to lie on: a seat of exactly two tiles (the game flags these as beds too). */
    static boolean isCouch(IsoObject o) {
        if (o == null || o.getSquare() == null || o.getProperties() == null || !o.getProperties().has(IsoFlagType.bed)
                || NpcDowned.isRealBed(o)) return false;
        var sprite = o.getSprite();
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        if (grid == null || grid.getWidth() * grid.getHeight() != 2) return false;
        var seats = zombie.seating.SeatingManager.getInstance();
        if (seats.getTilePositionCount(o) <= 0) return false;
        String facing = seats.getFacingDirection(o);
        // It faces across its length: along x it looks north or south, along y east or west.
        return grid.getWidth() == 2 ? ("N".equals(facing) || "S".equals(facing)) : ("E".equals(facing) || "W".equals(facing));
    }

    /** Nobody on it, and a free square beside it to get on from. */
    private boolean couchFree(IsoObject o) {
        int[] at = bedOrigin(o);
        var grid = o.getSprite().getSpriteGrid();
        for (int x = at[0]; x < at[0] + grid.getWidth(); x++) {
            for (int y = at[1]; y < at[1] + grid.getHeight(); y++) {
                IsoGridSquare sq = her.getCell().getGridSquare(x, y, at[2]);
                if (sq == null) return false;
                var on = sq.getMovingObjects();
                for (int i = 0; i < on.size(); i++) if (on.get(i) != her) return false;
            }
        }
        return besideBed(o) != null;
    }

    /** The nearest free couch on this floor of the building, the room of that square first. */
    private IsoObject couchNear(IsoGridSquare from) {
        return couchNear(from, false);
    }

    /** fromOutdoors: from outside a building, a sofa inside a house close by counts (she walks there; never a bench
     *  out in the open). Off for sleeping with him, which puts her on it at once (2026-12-28). */
    private IsoObject couchNear(IsoGridSquare from, boolean fromOutdoors) {
        if (from == null || (from.getBuilding() == null && !fromOutdoors)) return null;
        boolean outdoors = from.getBuilding() == null;
        IsoObject best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -SLEEP_PLACE_TILES; dx <= SLEEP_PLACE_TILES; dx++) {
            for (int dy = -SLEEP_PLACE_TILES; dy <= SLEEP_PLACE_TILES; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(from.getX() + dx, from.getY() + dy, from.getZ());
                if (sq == null || sq.getBuilding() == null || (!outdoors && sq.getBuilding() != from.getBuilding())) continue;
                float gap = Math.abs(dx) + Math.abs(dy) + (sq.getRoom() != from.getRoom() ? 6 : 0);
                if (gap >= bestGap) continue;
                var objects = sq.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject o = objects.get(i);
                    if (!isCouch(o) || failedBed(o) || !couchFree(o)) continue;
                    bestGap = gap;
                    best = o;
                    break;
                }
            }
        }
        return best;
    }

    /** Off to the nearest couch to sleep on it; false when there is none. */
    private boolean toCouch() {
        IsoObject sofa = couchNear(her.getCurrentSquare(), true);
        if (sofa == null) return false;
        toBed(sofa, true);
        couch = sofa;
        return true;
    }

    /** Put on the couch, lying along it; from is the square she stood on (null: any free one beside it). */
    private boolean lieOnCouch(IsoObject o, IsoGridSquare from) {
        if (!isCouch(o) || !couchFree(o)) return false;
        IsoGridSquare beside = from != null && from.isFree(false) ? from : besideBed(o);
        if (beside == null) return false;
        int[] at = bedOrigin(o);
        var grid = o.getSprite().getSpriteGrid();
        boolean alongX = grid.getWidth() == 2;
        String facing = zombie.seating.SeatingManager.getInstance().getFacingDirection(o);
        float fx = "E".equals(facing) ? 1 : "W".equals(facing) ? -1 : 0;
        float fy = "S".equals(facing) ? 1 : "N".equals(facing) ? -1 : 0;
        // The middle of the two tiles, a little to the front of the seat. Her pose stretches out ahead of where she
        // is, so she is set back toward the head's end, looking along the couch (west along x, north along y).
        float x = at[0] + grid.getWidth() / 2.0f + fx * COUCH_FRONT + (alongX ? COUCH_HEAD : 0);
        float y = at[1] + grid.getHeight() / 2.0f + fy * COUCH_FRONT + (alongX ? 0 : COUCH_HEAD);
        couch = o;
        couchFrom = beside;
        couchX = x;
        couchY = y;
        couchDir = alongX ? zombie.iso.IsoDirections.W : zombie.iso.IsoDirections.N;
        her.setZ(at[2]);
        her.setLastZ(at[2]);
        holdOnCouch();
        System.out.println("[LLMNPC] care: on the couch at " + at[0] + "," + at[1] + " (facing " + facing + ")");
        return true;
    }

    /** Kept where she was laid: the end of her walk, or the seat's own collision, moved her 0.3 of a tile along it. */
    private void holdOnCouch() {
        if (couch == null || couchDir == null) return;
        if (Math.abs(her.getX() - couchX) > 0.02f || Math.abs(her.getY() - couchY) > 0.02f) {
            her.setX(couchX);
            her.setLastX(couchX);
            her.setY(couchY);
            her.setLastY(couchY);
        }
        if (her.getDir() != couchDir) her.setDir(couchDir);
    }

    /**
     * Awake again: off the couch, onto the square she got on from. Also for any other piece of furniture she finds
     * herself inside when she wakes (a save loaded while she lay on a couch): a free square next to her.
     */
    private void offCouch() {
        IsoGridSquare to = couchFrom;
        couch = null;
        couchFrom = null;
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null || mine.isFree(false)) return;
        if (to == null || !to.isFree(false) || to.getZ() != mine.getZ()) to = besideTile(mine);
        if (to == null) return;
        float x = to.getX() + 0.5f, y = to.getY() + 0.5f;
        her.setX(x);
        her.setLastX(x);
        her.setY(y);
        her.setLastY(y);
        System.out.println("[LLMNPC] care: up off the couch, to " + to.getX() + "," + to.getY());
    }

    /** Off to a bed to sleep in it, or (floor) to sleep on the floor beside it. */
    private void toBed(IsoObject bed, boolean floor) {
        begin(Job.REST_BED, false);
        floorBeside = floor;
        bedSleep = true;
        bedSleepStarted = false;
        restBed = bed;
        bedX = bed.getSquare().getX();
        bedY = bed.getSquare().getY();
        bedZ = bed.getSquare().getZ();
        restLyingSince = -1;
        restWalkSeconds = 0;
        getOnSeconds = 0;
        walking = false;
        report = "sleeping=1";
        System.out.println("[LLMNPC] care: to the bed at " + bed.getSquare().getX() + "," + bed.getSquare().getY() + "," + bed.getSquare().getZ()
            + (floor ? " to sleep on the floor beside it" : " to sleep") + (sharingHisBed() ? " (his, shared)" : ""));
    }

    /** "equip [words]": a weapon by name, "best" (melee) or "gun". */
    void orderEquip(String words, boolean mayWear) {
        String w = NpcHands.bareName(words);
        HandWeapon weapon = w.isEmpty() || w.equals("best") || w.equals("melee") ? bestMelee()
            : w.equals("gun") ? bestGun() : null;
        InventoryItem chosen = weapon;
        if (chosen == null && !(w.isEmpty() || w.equals("best") || w.equals("melee") || w.equals("gun"))) {
            chosen = named(words, false);
        }
        if (chosen == null) {
            her.careResult("no_such_item");
            report = "equip=none";
            return;
        }
        // Clothing and bags she puts on (boots from a body, 2026-11-14), replacing what she wore there.
        // Where it goes on her: clothing by its body location, a bag or belt by canBeEquipped (which is
        // empty for clothing: boots went into her hand, 2026-11-14).
        var wornAt = chosen instanceof HandWeapon ? null : chosen.IsClothing() ? chosen.getBodyLocation() : chosen.canBeEquipped();
        if (wornAt != null) {
            if (!mayWear) {
                her.careResult("wear_not_yet");   // affinity below LLMNPC_Affinity.WEAR_FROM
                report = "equip=not_yet";
                return;
            }
            var place = wornAt;
            InventoryItem before = her.getWornItem(place);
            if (before != null && before != chosen) her.removeWornItem(before);
            if (her.isEquipped(chosen) && !her.getWornItems().contains(chosen)) her.removeFromHands(chosen);
            her.setWornItem(place, chosen);
            her.onWornItemsChanged();
            her.resetModelNextFrame();
            report = "worn=" + chosen.getDisplayName() + (before != null && before != chosen ? ",off=" + before.getDisplayName() : "");
            her.careResult("equipped");
            return;
        }
        hold(chosen);
        report = "equipped=" + chosen.getDisplayName();
        her.careResult("equipped");
    }

    /** Woken by the player speaking to her, or by an order. */
    void wakeFor(String why) {
        if (job == Job.SLEEP) {
            wake(why);
        } else if (job == Job.REST_BED && bedSleep && restLyingSince >= 0) {
            outOfBed(why, false);
        }
    }

    /** Fast asleep: past the first half hour of sleep, on the floor or in bed. */
    boolean deepAsleep() {
        double now = NpcDowned.hours();
        if (job == Job.SLEEP) return sleptSince >= 0 && now - sleptSince >= DEEP_SLEEP_HOURS;
        return job == Job.REST_BED && restLyingSince >= 0 && now - restLyingSince >= DEEP_SLEEP_HOURS;
    }

    /** Woken up on purpose ("Wake Amy up", or talked to until she woke): out of bed too. */
    void wakeUp(String why) {
        wokenAt = NpcDowned.hours();
        if (job == Job.SLEEP) {
            wake(why);
        } else if (job == Job.REST_BED && restLyingSince >= 0) {
            outOfBed(why, false);
        }
    }

    /** A loud sound she is within reach of (a shout, a shot, an alarm); her own is left out. */
    private boolean loudNoise() {
        for (var sound : zombie.WorldSoundManager.instance.soundList) {
            if (sound == null || sound.source == her || sound.radius < LOUD_NOISE_RADIUS) continue;
            if (sound.source instanceof zombie.iso.objects.IsoRadio || sound.source instanceof zombie.iso.objects.IsoTelevision) continue;
            // Farm animals call all day: one 15 tiles off got her out of bed every time (2026-11-26, a farm house).
            if (sound.source instanceof zombie.characters.animals.IsoAnimal) continue;
            if (Math.abs(sound.z - her.getZ()) > 1) continue;
            double gap = Math.hypot(sound.x - her.getX(), sound.y - her.getY());
            if (gap <= sound.radius && gap <= LOUD_NOISE_NEAR_TILES) {
                System.out.println("[LLMNPC] woken by a sound: " + (sound.source == null ? "no source" : sound.source.getClass().getSimpleName())
                    + ", radius " + sound.radius + ", " + Math.round(gap) + " tiles off");
                return true;
            }
        }
        return false;
    }

    /**
     * In bed: no reflexes run (she bandaged herself in bed and got up mid-treatment, 2026-11-16). The
     * rest goes on here; true while she still lies there.
     */
    private boolean keepResting() {
        steerRestBed();
        if (job != Job.REST_BED || restLyingSince < 0) return false;
        float health = her.getHealth() * 100f;
        if (her.beingTreated() || health > healthInBed) healthInBed = health;
        // Asleep with him, or because he sleeps (2026-12-13: a thump 19 tiles off woke her twice in 10 s while he slept on):
        // noises wake neither; a zombie near, or a hurt, does.
        if (!withHim && !withPlayer && loudNoise()) {
            outOfBed("noise", false);
        } else if (healthInBed - health > REST_WAKE_HURT) {
            outOfBed("hurt", false);
        }
        return job == Job.REST_BED && restLyingSince >= 0;
    }

    /** Any new order ends what she was doing for herself. */
    void cancel() {
        withHim = false;
        if (job == Job.SLEEP) {
            wake("order");
        }
        if (job == Job.REST_BED && restLyingSince >= 0) {
            her.setVariable("OnBedAnim", "Awake");
            her.setVariable("forceGetUp", true);
            IsoGridSquare off = offBedSpot();
            if (off != null) her.stepOffBedTo(off);
        }
        restBed = null;
        restLyingSince = -1;
        couch = null;
        couchFrom = null;
        stopAnimation();
        job = Job.NONE;
        item = null;
        tap = null;
        walking = false;
        reflex = false;
    }

    // ---------------------------------------------------------------- reflexes

    /**
     * Her own needs, checked each frame when nothing more pressing runs: drink, then eat, then
     * sleep when very tired with nothing to do. Following, she stops only with the player close
     * and not moving off; the player asleep counts as staying put.
     */
    void watchNeeds() {
        if (busy() || !her.careCanStart()) {
            return;
        }
        try {
            checkNeeds();
        } catch (RuntimeException exc) {
            failed("needs", exc);   // a broken check must never stop her fighting (it did, every frame)
        }
    }

    private void checkNeeds() {
        boolean following = her.careFollowTarget() != null;
        IsoGameCharacter player = her.careFollowTarget();
        boolean playerStill = player == null || player.isAsleep()
            || (her.DistTo(player) <= PLAYER_NEAR_TILES && !player.isPlayerMoving());
        if (!playerStill) {
            return;
        }
        if (level(MoodleType.THIRST) >= THIRSTY_LEVEL) {
            InventoryItem drink = bestDrink();
            if (drink != null) {
                startDrink(drink, true);
                return;
            }
            IsoObject water = level(MoodleType.THIRST) < TAP_THIRSTY_LEVEL ? null
                : nearestTap(following ? TAP_FOLLOW_RANGE : TAP_RANGE);   // following: only one close by
            if (water != null) {
                startTap(water, true);
                return;
            }
        }
        if (level(MoodleType.HUNGRY) >= HUNGRY_LEVEL) {
            InventoryItem food = bestFood(true);
            if (food != null) {
                startEat(food, true);
                return;
            }
        }
        IsoGameCharacter mate = sleepMate();
        boolean playerSleeps = mate != null && mate.isAsleep() && level(MoodleType.TIRED) >= 1;
        // A walk order she has arrived at (waiting at a spot) is idle too: only one still under way is not (2026-12-13:
        // told to wait, she was never idle and never went to bed however tired).
        boolean idle = !following && !(her.careHasWalkOrder() && her.careWalking());
        boolean justWoken = NpcDowned.hours() - wokenAt < AWAKE_AFTER_WOKEN_HOURS;
        if ((playerSleeps || (idle && !justWoken && level(MoodleType.TIRED) >= TIRED_SLEEP_LEVEL))
                && her.careCalmSeconds() >= CALM_BEFORE_SLEEP_SECONDS && quietAround()) {
            if (!playerSleeps) {
                IsoObject bed = nearestBed();
                if (bed != null) {
                    toBed(bed, false);
                    reflex = true;
                    return;
                }
                IsoGridSquare mine = her.getCurrentSquare();
                if (mine == null || mine.isOutside()) return;
                her.careRememberOrder();
                if (toCouch()) {
                    reflex = true;
                    return;
                }
            }
            startSleep(true);
            withPlayer = playerSleeps;
        }
    }

    /** Her hands: a broken weapon or none is swapped for the best she carries (a gun is left be). */
    void watchHands() {
        // The game keeps "asleep" through a save: loaded asleep in bed, she had no sleep job to wake from, and every
        // walk after stood still (2026-11-26). Asleep with no sleep of hers running and not knocked out: awake.
        if (her.isAsleep() && job != Job.SLEEP && job != Job.REST_BED && "up".equals(her.downPhase())) {
            her.setForceWakeUpTime(-1.0f);
            her.setAsleep(false);
            if (her.isOnBed()) her.setBed(null);
            System.out.println("[LLMNPC] asleep with no sleep of hers running (a load?): woke her");
            offCouch();
        }
        if ((equipIn -= her.careFrameSeconds()) > 0 || job == Job.SLEEP) {
            return;
        }
        equipIn = EQUIP_CHECK_SECONDS;
        try {
            checkHands();
        } catch (RuntimeException exc) {
            failed("hands", exc);
        }
    }

    // ---------------------------------------------------------------- her weapon at rest
    // 2026-12-20: she kept a bat in hand through peaceful downtime beside an unarmed player, and with a rifle in
    // her hands a cigarette showed no smoking at all (the two-handed hold kept her arms). Calm for a while, the
    // weapon goes on her back (a rifle, a bat) or into her bag; danger, and it is in her hands again at once.

    static final float REST_AFTER_SECONDS = 20f;    // no danger this long: the weapon goes away
    static final float READY_TILES = 16f;           // a zombie she sees this near: the weapon is out
    private static final java.util.Map<String, String[]> BACK = java.util.Map.of(   // the game's own back slot: bare, with a bag
        "BigWeapon", new String[] {"Big Weapon On Back", "Big Weapon On Back with Bag"},
        "BigBlade", new String[] {"Blade On Back", "Big Blade On Back with Bag"},
        "Racket", new String[] {"Racket On Back", "Racket Back with Bag"},
        "Shovel", new String[] {"Shovel Back", "Shovel Back with Bag"},
        "Rifle", new String[] {"Rifle On Back", "Rifle On Back with Bag"},
        "Sword", new String[] {"Blade On Back", "Big Blade On Back with Bag"});
    private HandWeapon rested;
    private float calmSeconds;
    private InventoryItem lastHeld;

    /** A cigarette, not a meal, is what she has at her mouth now. */
    boolean smoking() {
        return job == Job.EAT && item instanceof Food food && "Cigarettes".equals(food.getEatType());
    }

    /** The weapon she has put away for now, or null. */
    HandWeapon rested() {
        return rested;
    }

    void watchPosture() {
        try {
            InventoryItem held = her.getPrimaryHandItem();
            // A weapon that has just come into her hand, however it got there (the player put it there in her
            // equipment window, 2026-12-22: it went straight back on her back), stays out a while like any other.
            if (held != lastHeld) {
                if (held instanceof HandWeapon) calmSeconds = 0;
                lastHeld = held;
            }
            if (rested != null && (held == rested || rested.isBroken() || !her.careItems().contains(rested))) {
                offBack(rested);        // taken in hand some other way, broken, or no longer hers
                rested = null;
            }
            if (her.careDanger(READY_TILES)) {
                calmSeconds = 0;
                if (!(held instanceof HandWeapon) && job != Job.SLEEP) {
                    HandWeapon weapon = rested != null ? rested : bestMelee();
                    if (weapon != null) {
                        hold(weapon);
                        System.out.println("[LLMNPC] hands: danger, " + weapon.getDisplayName() + " out");
                    }
                }
                return;
            }
            calmSeconds += her.careFrameSeconds();
            if (calmSeconds >= REST_AFTER_SECONDS && held instanceof HandWeapon && job == Job.NONE && !her.careHandsBusy()) {
                putAway("calm");
            }
        } catch (RuntimeException exc) {
            failed("posture", exc);
        }
    }

    // ---------------------------------------------------------------- her flashlight (2026-12-21)
    // Dark where she stands and a working flashlight on her: it is in her off hand and on. Light again, asleep or
    // down: off and away. A weapon that needs both hands (a rifle) leaves no hand for it, as for him; a bat she
    // then holds in one hand. His word (the lights step, where flashlight) stands until the light around her changes.

    static final float LIGHT_CHECK_SECONDS = 1.5f;
    private float lightIn;
    private InventoryItem lit;          // the flashlight of hers that is on now
    private String lightWish = "auto";  // "auto", "on", "off"
    private boolean lightDark;

    boolean lightOn() {
        return lit != null && lit.isActivated() && lit.isEmittingLight() && her.getSecondaryHandItem() == lit;
    }

    private InventoryItem workingLight() {
        InventoryItem best = null;
        for (InventoryItem item : her.careItems()) {
            if (item.canBeActivated() && item.getLightStrength() > 0 && item.getCurrentUsesFloat() > 0.001f
                    && (best == null || item.getCurrentUsesFloat() > best.getCurrentUsesFloat())) best = item;
        }
        return best;
    }

    String orderLight(boolean on) {
        if (on && workingLight() == null) return "you carry no flashlight that works";
        if (on && her.getPrimaryHandItem() instanceof HandWeapon weapon && weapon.isRequiresEquippedBothHands() && rested != weapon) {
            return "your " + weapon.getDisplayName() + " needs both hands: no hand for the flashlight while you hold it";
        }
        lightWish = on ? "on" : "off";
        lightIn = 0;
        return "";
    }

    void watchLight() {
        if ((lightIn -= her.careFrameSeconds()) > 0) return;
        lightIn = LIGHT_CHECK_SECONDS;
        try {
            boolean dark = her.careDark();
            if (dark != lightDark) {
                lightDark = dark;
                lightWish = "auto";     // his word was for the dark, or the light, that has now passed
            }
            boolean want = (lightWish.equals("on") || (lightWish.equals("auto") && dark))
                && job != Job.SLEEP && job != Job.REST_BED && !her.isAsleep() && "up".equals(her.downPhase());
            InventoryItem held = her.getSecondaryHandItem();
            if (lit != null && (held != lit || !her.careItems().contains(lit))) {
                if (lit.isActivated()) lit.setActivated(false);     // taken from her hand some other way
                System.out.println("[LLMNPC] light: " + lit.getDisplayName() + " left her hand");
                lit = null;
            }
            if (her.careHandsBusy() && lit == null) return;         // her hands are at something: not now
            InventoryItem primary = her.getPrimaryHandItem();
            boolean bothHands = primary instanceof HandWeapon weapon && weapon.isRequiresEquippedBothHands();
            if (want && !bothHands && lit == null) {
                InventoryItem torch = workingLight();
                if (torch == null || (held != null && held != primary && held != torch)) return;     // none, or her off hand holds a tool
                // In her hand it is in her main inventory, as the game's own equipping has it (not left in a bag).
                if (torch.getContainer() != null && torch.getContainer() != her.getInventory()) {
                    torch.getContainer().Remove(torch);
                    her.getInventory().AddItem(torch);
                }
                her.setSecondaryHandItem(torch);
                torch.setActivated(true);
                lit = torch;
                her.resetEquippedHandsModels();
                System.out.println("[LLMNPC] light: " + torch.getDisplayName() + " on (" + (dark ? "dark" : "asked") + ")");
            } else if (lit != null && (!want || bothHands || lit.getCurrentUsesFloat() <= 0.001f)) {
                lit.setActivated(false);
                her.setSecondaryHandItem(primary instanceof HandWeapon weapon && weapon.isTwoHandWeapon() ? primary : null);
                System.out.println("[LLMNPC] light: " + lit.getDisplayName() + " off");
                lit = null;
                her.resetEquippedHandsModels();
            }
        } catch (RuntimeException exc) {
            failed("light", exc);
        }
    }

    private void putAway(String why) {
        if (!(her.getPrimaryHandItem() instanceof HandWeapon weapon)) return;
        if (rested != null) offBack(rested);
        her.setPrimaryHandItem(null);
        if (her.getSecondaryHandItem() == weapon) her.setSecondaryHandItem(null);
        rested = weapon;
        String[] spots = weapon.getAttachmentType() == null ? null : BACK.get(weapon.getAttachmentType());
        if (spots != null) {
            String spot = spots[her.getClothingItem_Back() != null ? 1 : 0];
            her.setAttachedItem(spot, weapon);
            weapon.setAttachedSlot(1);
            weapon.setAttachedSlotType("Back");
            weapon.setAttachedToModel(spot);
        }
        her.resetEquippedHandsModels();
        System.out.println("[LLMNPC] hands: " + why + ", " + weapon.getDisplayName() + (spots != null ? " on her back" : " in her bag"));
    }

    private void offBack(HandWeapon weapon) {
        if (weapon.getAttachedToModel() == null) return;
        her.removeAttachedItem(weapon);
        weapon.setAttachedSlot(-1);
        weapon.setAttachedSlotType(null);
        weapon.setAttachedToModel(null);
    }

    private void checkHands() {
        InventoryItem held = her.getPrimaryHandItem();
        boolean broken = held instanceof HandWeapon weapon && weapon.isBroken();
        boolean empty = held == null;
        if (!broken && !empty) {
            return;
        }
        // Empty-handed because it is calm: they stay empty (watchPosture arms her when there is danger).
        if (empty && (rested != null || calmSeconds >= REST_AFTER_SECONDS)) {
            return;
        }
        HandWeapon best = bestMelee();
        if (best != null && best != held) {
            hold(best);
            report = "equipped=" + best.getDisplayName() + (broken ? ",broken=" + held.getDisplayName() : "");
            System.out.println("[LLMNPC] hands: " + report);
        }
    }

    // ---------------------------------------------------------------- each frame

    /** Runs the job in hand; called by NpcBody.drive when nothing more urgent runs. */
    void steer() {
        try {
            switch (job) {
                case EAT, DRINK -> steerConsume();
                case DRINK_TAP, WASH -> steerTap();
                case SLEEP -> steerSleep();
                case GIVE -> steerGive();
                case TAKE -> steerTake();
                case REST_BED -> steerRestBed();
                default -> { }
            }
        } catch (RuntimeException exc) {
            failed("steer", exc);
            end("care_error", "");
        }
    }

    /**
     * Asleep, the fight reflexes must not run: she wakes first. Called before her reflexes.
     * True while she is still asleep.
     */
    boolean keepSleeping() {
        if (job == Job.REST_BED && restLyingSince >= 0) {
            return keepResting();
        }
        if (job != Job.SLEEP) {
            return false;
        }
        if (withHim) {
            if (!sleepOn()) {
                wake("after_him");
                return false;
            }
            if (!her.isAsleep()) sleepAgain();
        }
        if (!her.isAsleep()) {
            // The engine woke her: rested, or the hour it set came.
            float hours = her.getAsleepTime();
            finishSleep("slept=" + String.format("%.1fh", hours), "slept");
            return false;
        }
        IsoZombie near = zombieNear();
        if (near != null) {
            wake("zombie");
            return false;
        }
        if (her.beingTreated()) healthAsleep = Math.max(healthAsleep, her.getHealth() * 100f);
        if (healthAsleep - her.getHealth() * 100f > WAKE_HURT && !her.beingTreated()) {
            wake("hurt");
            return false;
        }
        // Asleep with him, or because he sleeps (2026-12-13: a thump 19 tiles off woke her twice in 10 s while he slept on):
        // noises wake neither; a zombie near, or a hurt, does.
        if (!withHim && !withPlayer && loudNoise()) {
            wake("noise");
            return false;
        }
        IsoGameCharacter player = her.careFollowTarget();
        if (withHim) return true;       // she sleeps on after him (sleepOn), wherever he walks
        if (player != null && !player.isAsleep() && her.DistTo(player) > WAKE_PLAYER_GONE_TILES) {
            wake("player_left");
            return false;
        }
        IsoGameCharacter mate = player != null ? player : zombie.characters.IsoPlayer.players[0];
        if (withPlayer && mate != null && !mate.isAsleep()) {
            wake("player_woke");
            return false;
        }
        return true;
    }

    void pathFinished() {
        walking = false;
    }

    void pathFailed() {
        walking = false;
        if (++pathFailures >= GIVE_UP_PATH_FAILURES) {
            if ((job == Job.DRINK_TAP || job == Job.WASH) && nextTap()) return;
            end(job == Job.GIVE ? "give_unreachable" : job == Job.TAKE ? "take_unreachable" : "tap_unreachable", "");
        }
    }

    /** The tap she could not get to is set aside and the next nearest one taken; false when none is left. */
    private boolean nextTap() {
        if (tap != null) tapsTried.add(tap);
        tapsTriedAt = System.currentTimeMillis();
        IsoObject other = nearestTap(TAP_RANGE);
        if (other == null || tapsTried.size() > 4) return false;
        tap = other;
        tapSeconds = 0;
        pathFailures = 0;
        her.careStopPath("drinking");
        return true;
    }

    boolean walking() {
        return walking;
    }

    // ---------------------------------------------------------------- eating and drinking

    /** A cigarette for her character pack (Amy, 2026-12-09): eaten as the game smokes one (its own animation and
     *  stress relief), as a reflex, so whatever she was doing carries on after. False when busy or not smokable. */
    boolean smoke(InventoryItem item) {
        if (job != Job.NONE || !(item instanceof Food) || !her.getInventory().containsRecursive(item)) return false;
        startEat(item, true);
        return true;
    }

    private void startEat(InventoryItem food, boolean byReflex) {
        begin(Job.EAT, byReflex);
        item = food;
        float pct = portion((Food) food);
        seconds = EAT_BASE_SECONDS + EAT_FULL_SECONDS * pct;
        her.careStopPath("eating");
    }

    private void startDrink(InventoryItem drink, boolean byReflex) {
        begin(Job.DRINK, byReflex);
        item = drink;
        seconds = DRINK_SECONDS;
        her.careStopPath("drinking");
    }

    private void startTap(IsoObject water, boolean byReflex) {
        begin(Job.DRINK_TAP, byReflex);
        tap = water;
        tapSeconds = 0;
        pathFailures = 0;
        seconds = DRINK_SECONDS;
        her.careStopPath("drinking");
    }

    private void begin(Job next, boolean byReflex) {
        if (byReflex) {
            her.careRememberOrder();
        }
        reflex = byReflex;
        job = next;
        animating = false;
    }

    private void steerConsume() {
        if (item == null || !her.getInventory().containsRecursive(item)) {
            end(job == Job.EAT ? "no_food" : "no_drink", "");
            return;
        }
        if (!animating) {
            startAnimation(job == Job.EAT ? "Eat" : "Drink", item instanceof Food food ? food.getEatType() : null,
                item instanceof Food food && food.getCustomEatSound() != null ? food.getCustomEatSound()
                    : job == Job.EAT ? "Eating" : "DrinkingFromBottle");
        }
        if ((seconds -= her.careFrameSeconds()) > 0) {
            return;
        }
        // end() clears `item`: mark the leftovers before it (2026-11-16: the mark ran after end() on a null item,
        // threw, and the brain heard care_error instead of "ate").
        InventoryItem consumed = item;
        String name = consumed.getDisplayName();
        if (job == Job.EAT) {
            Food food = (Food) consumed;
            boolean bad = food.isRotten() || food.isBurnt();
            boolean smoked = "Cigarettes".equals(food.getEatType());
            her.Eat(food, portion(food));
            end("ate", (smoked ? "smoked=" : "ate=") + name + (bad ? ",bad=1" : ""));
        } else {
            drinkFrom(consumed);
            end("drank", "drank=" + name);
        }
    }

    /** As the engine's own autoDrink: twice her thirst, at most what the bottle holds. */
    private void drinkFrom(InventoryItem drink) {
        FluidContainer fluid = drink.getFluidContainer();
        if (fluid != null && fluid.getAmount() > 0) {
            float needed = Math.max(0.1f, stat(CharacterStat.THIRST) * 2.0f);
            float pct = Math.min(1.0f, needed / fluid.getAmount());
            her.DrinkFluid(drink, pct, false);
        } else if (drink instanceof Food food) {
            her.Eat(food, 1.0f);
        }
    }

    private void steerTap() {
        if (tap == null || tap.getSquare() == null || !tap.hasWater()) {
            end(job == Job.WASH ? "no_water" : "no_drink", "");
            return;
        }
        if ((tapSeconds += her.careFrameSeconds()) > TAP_GIVE_UP_SECONDS) {
            if (!nextTap()) end("tap_unreachable", "");   // a route that never finishes must not hold her for ever
            return;
        }
        float gap = gapTo(tap.getSquare());
        IsoGridSquare mine = her.getCurrentSquare();
        boolean adjacent = mine != null && Math.abs(mine.getX() - tap.getSquare().getX()) <= 1
            && Math.abs(mine.getY() - tap.getSquare().getY()) <= 1 && mine.getZ() == tap.getSquare().getZ()
            && !tap.getSquare().isBlockedTo(mine);
        if (gap > REACH_TILES && !adjacent) {
            if (!walking && !her.careWalking()) {
                IsoGridSquare spot = besideTap(tap.getSquare());
                if (spot == null || spot == mine) {
                    if (!nextTap()) end("tap_unreachable", "");
                    return;
                }
                walking = true;
                her.careWalkTo(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ(), "drinking");
            }
            return;
        }
        if (walking || her.careWalking()) {
            walking = false;
            her.careStopPath(job == Job.WASH ? "washing" : "drinking");
        }
        if (!animating) {
            her.faceThisObject(tap);
            if (job == Job.WASH) {
                startAnimation("WashFace", null, "WashYourself");
                her.reportEvent("EventWashClothing");
            } else {
                startAnimation("drink_tap", null, "DrinkingFromTap");
            }
        }
        if ((seconds -= her.careFrameSeconds()) > 0) {
            return;
        }
        if (job == Job.WASH) {
            washAtTap();
            return;
        }
        float amount = Math.min(tap.getFluidAmount(), Math.max(0.1f, stat(CharacterStat.THIRST) * 2.0f));
        FluidContainer sip = tap.moveFluidToTemporaryContainer(amount);
        her.DrinkFluid(sip, 1.0f);
        FluidContainer.DisposeContainer(sip);
        end("drank", "drank=tap");
    }

    /** The best food she carries: what spoils first, then what fits her hunger; never raw meat or rotten. */
    private InventoryItem bestFood(boolean onlyGood) {
        Food best = null;
        double bestScore = Double.MAX_VALUE;
        float hunger = stat(CharacterStat.HUNGER);
        for (InventoryItem candidate : her.careItems()) {
            if (!(candidate instanceof Food food) || !edible(food, onlyGood) || NpcHands.isDrink(food)) continue;
            double perishable = food.getOffAgeMax() < 1_000_000 ? 0 : 1;
            double fit = Math.abs(Math.abs(food.getHungerChange()) - hunger);
            double score = perishable * 10 + fit;
            if (score < bestScore) {
                bestScore = score;
                best = food;
            }
        }
        return best;
    }

    /** Water first, then any other drink. */
    private InventoryItem bestDrink() {
        ArrayList<InventoryItem> own = new ArrayList<>(her.careItems());
        InventoryItem water = her.getWaterSource(own);
        if (water != null && water.getFluidContainer() != null && !water.getFluidContainer().isPoisonous()) {
            return water;
        }
        for (InventoryItem candidate : own) {
            if (candidate instanceof Food food && NpcHands.isDrink(food) && edible(food, true)) {
                return food;
            }
        }
        // B42 sodas and juice are plain items holding a fluid (Base.Pop: EatType Popcan, ColaDiet).
        for (InventoryItem candidate : own) {
            FluidContainer fluid = candidate.getFluidContainer();
            if (fluid != null && fluid.getAmount() >= 0.05f && !fluid.isPoisonous()
                    && !fluid.isCategory(FluidCategory.Hazardous) && !fluid.isCategory(FluidCategory.Alcoholic)
                    && (fluid.isCategory(FluidCategory.Beverage) || fluid.isCategory(FluidCategory.Water))) {
                return candidate;
            }
        }
        return null;
    }

    // ---------------------------------------------------------------- her own small reserve (2026-12-21)
    // A few things kept on her for herself: dressings, a drink, something to eat. With nothing else to do and a
    // container right beside her that holds what she is short of, she takes just enough to be back at her level.
    // (2026-12-20: bitten and out of dressings three times in one evening.)

    /** What a thing is to her reserve, by what she herself would use: "dressing", "drink", "food", or "". */
    static String reserveKind(InventoryItem item) {
        if (item == null || item instanceof zombie.inventory.types.InventoryContainer) return "";
        if (item.isCanBandage()) return item.getType().contains("Dirty") ? "" : "dressing";
        if (item instanceof Food food) {
            if (!edible(food, true)) return "";
            return NpcHands.isDrink(food) ? "drink" : "food";
        }
        FluidContainer fluid = item.getFluidContainer();
        if (fluid != null && fluid.getAmount() >= 0.25f && !fluid.isPoisonous()
                && !fluid.isCategory(FluidCategory.Hazardous) && !fluid.isCategory(FluidCategory.Alcoholic)
                && (fluid.isCategory(FluidCategory.Beverage) || fluid.isCategory(FluidCategory.Water))) {
            return "drink";
        }
        return "";
    }

    /** How many of each kind she is short of, by levels given as "dressing=2,drink=1,food=1". */
    java.util.Map<String, Integer> reserveShort(String levels) {
        java.util.Map<String, Integer> lack = new java.util.LinkedHashMap<>();
        for (String part : levels.split(",")) {
            String[] kv = part.trim().split("=");
            if (kv.length == 2) lack.put(kv[0].trim(), Integer.parseInt(kv[1].trim()));
        }
        for (InventoryItem own : her.careItems()) lack.computeIfPresent(reserveKind(own), (k, n) -> n - 1);
        lack.values().removeIf(n -> n <= 0);
        return lack;
    }

    /** From this container, what brings her back to those levels and no more. The names of what she took. */
    java.util.List<String> reserveTopUp(zombie.inventory.ItemContainer box, String levels) {
        java.util.List<String> taken = new ArrayList<>();
        java.util.Map<String, Integer> lack = reserveShort(levels);
        if (lack.isEmpty() || box == null) return taken;
        for (InventoryItem item : new ArrayList<>(box.getItems())) {
            String kind = reserveKind(item);
            Integer n = lack.get(kind);
            if (n == null || n <= 0) continue;
            if (!her.getInventory().hasRoomFor(her, item) || !NpcHands.fitsLoad(her, item)) continue;
            NpcHands.take(item, her);
            taken.add(item.getDisplayName());
            lack.put(kind, n - 1);
        }
        if (!taken.isEmpty()) System.out.println("[LLMNPC] reserve: took " + taken);
        return taken;
    }

    private static boolean edible(Food food, boolean onlyGood) {
        if (food.getScriptItem() != null && Boolean.TRUE.equals(food.getScriptItem().isCantEat())) return false;
        if (food.isFrozen() || food.isSpice() || food.getPoisonPower() > 0) return false;
        if (food.getRequireInHandOrInventory() != null && !food.getRequireInHandOrInventory().isEmpty()) return false;
        if (food.isbDangerousUncooked() && !food.isCooked()) return false;
        if (onlyGood && (food.isRotten() || food.isBurnt())) return false;
        // Fishing bait (2026-12-14: hungry, she ate a worm from her fishing kit): worms and insects only when
        // there is nothing else.
        if (onlyGood && (food.getType().contains("Worm") || "Insect".equalsIgnoreCase(food.getFoodType()))) return false;
        return food.getHungChange() < 0 || NpcHands.isDrink(food);
    }

    /** Enough to end her hunger, in quarters as the game's menu offers, at least a quarter. */
    private float portion(Food food) {
        float whole = Math.abs(food.getHungerChange());
        if (whole <= 0.0001f) return 1.0f;
        float wanted = stat(CharacterStat.HUNGER) / whole;
        if (wanted >= 0.75f) return 1.0f;
        if (wanted >= 0.375f) return 0.5f;
        return 0.25f;
    }

    /** By name, whole words first ("beans" finds Canned Beans); food only if asked to eat. */
    private InventoryItem named(String words, boolean food) {
        String w = NpcHands.bareName(words);
        InventoryItem loose = null;
        for (InventoryItem candidate : her.careItems()) {
            if (food && !(candidate instanceof Food)) continue;
            String name = candidate.getDisplayName().toLowerCase();
            String type = candidate.getType().toLowerCase();
            if (name.equals(w) || type.equals(w)) return candidate;
            if (loose == null && (name.contains(w) || type.contains(w.replace(" ", "")))) loose = candidate;
        }
        return loose;
    }

    /** Taps, sinks, barrels with clean water on her floor within range, nearest first; one in another
     * building than hers (or across its outer wall) counts a little further, not as missing. */
    private IsoObject nearestTap(int range) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return null;
        IsoObject best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -range; dx <= range; dx++) {
            for (int dy = -range; dy <= range; dy++) {
                IsoGridSquare square = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (square == null || square.isWaterSquare()) continue;
                float gap = (float) Math.hypot(dx, dy);
                if (gap > range) continue;
                if (square.getBuilding() != mine.getBuilding()) gap += OTHER_BUILDING_EXTRA_TILES;
                if (gap >= bestGap) continue;
                var objects = square.getObjects();   // PZArrayList: no iterator, index it
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject object = objects.get(i);
                    if (object.getSprite() == null || object.getSprite().getProperties().has(IsoFlagType.solidfloor)) continue;
                    // Not an animal trough (2026-11-26: her fill step drew water back out of one she had just filled).
                    if (object instanceof zombie.iso.objects.IsoFeedingTrough) continue;
                    if (object.hasWater() && !object.isTaintedWater() && object.getFluidAmount() > 0.1f && !tapsTried.contains(object)) {
                        best = object;
                        bestGap = gap;
                        break;
                    }
                }
            }
        }
        return best;
    }

    private IsoGridSquare besideTap(IsoGridSquare at) {
        IsoGridSquare spot = besideTile(at);
        if (spot != null || at == null) return spot;
        // A bed's tile with no free tile beside it (the head against the wall, a nightstand at the side): beside
        // another tile of the same bed (2026-12-14: "no bed to sleep in" at a double bed she had slept in before).
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        for (int[] d : sides) {
            IsoGridSquare n = her.getCell().getGridSquare(at.getX() + d[0], at.getY() + d[1], at.getZ());
            if (n == null) continue;
            var objects = n.getObjects();
            for (int i = 0; i < objects.size(); i++) {
                if (NpcDowned.isLyingBed(objects.get(i))) {
                    spot = besideTile(n);
                    if (spot != null) return spot;
                    break;
                }
            }
        }
        return null;
    }

    private IsoGridSquare besideTile(IsoGridSquare at) {
        if (at == null) return null;
        IsoGridSquare best = null;
        float bestGap = Float.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) continue;
                IsoGridSquare spot = her.getCell().getGridSquare(at.getX() + dx, at.getY() + dy, at.getZ());
                if (spot == null || !spot.isFree(false) || at.isBlockedTo(spot)) continue;
                float gap = gapTo(spot);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = spot;
                }
            }
        }
        return best;
    }

    // ---------------------------------------------------------------- sleeping

    /** Who she lies down with when he sleeps: the one she follows, else the player close by on her floor (2026-12-13:
     *  waiting by him at home, she stayed up all through his sleep). */
    private IsoGameCharacter sleepMate() {
        IsoGameCharacter followed = her.careFollowTarget();
        if (followed != null) return followed;
        zombie.characters.IsoPlayer him = zombie.characters.IsoPlayer.players[0];
        if (him == null || him == her || Math.abs(him.getZ() - her.getZ()) > 0.5f || her.DistTo(him) > SLEEP_MATE_TILES) return null;
        return him;
    }

    static final float SLEEP_MATE_TILES = 12f;

    private void startSleep(boolean byReflex) {
        begin(Job.SLEEP, byReflex);
        withPlayer = false;
        her.careStopPath("sleeping");
        lieOnFloor();
        float fatigue = stat(CharacterStat.FATIGUE);
        float hours = Math.max(3.0f, Math.min(12.0f, fatigue * 11.5f + 1.0f));
        float wakeAt = GameTime.getInstance().getTimeOfDay() + hours;
        her.setBed(null);
        her.setBedType("floor");
        her.setForceWakeUpTime(wakeAt >= 24 ? wakeAt - 24 : wakeAt);
        her.setAsleepTime(0.0f);
        her.setAsleep(true);
        healthAsleep = her.getHealth() * 100f;
        sleptSince = NpcDowned.hours();
        report = "sleeping=1";
        System.out.println("[LLMNPC] asleep, fatigue " + String.format("%.2f", fatigue) + ", wakes by " + wakeAt);
    }

    // Asleep on the floor she lies down (2026-12-16: "she says she's sleeping" sitting up on the ground): the
    // game's own asleep-in-bed clip, played as a whole-body action the way her knocked-down pose is.
    static String floorSleepAction = "LLMNPC_SleepFloor";
    private boolean floorPose;

    private void lieOnFloor() {
        floorPose = true;
        if (her.isSitOnGround()) her.setSitOnGround(false);
        her.setVariable("PerformingAction", floorSleepAction);
        her.setVariable("IsPerformingAnAction", true);
        her.setHideWeaponModel(true);
    }

    private void endFloorPose() {
        if (!floorPose) return;
        floorPose = false;
        if (floorSleepAction.equals(her.getVariableString("PerformingAction"))) {
            her.clearVariable("PerformingAction");
            her.setVariable("IsPerformingAnAction", false);
        }
        her.setHideWeaponModel(false);
    }

    /** Tests only: asleep on the floor where she stands, as when no bed is free. */
    void sleepOnFloorForTests() {
        if (job != Job.NONE) cancel();
        if (stat(CharacterStat.FATIGUE) < 0.7f) her.getStats().set(CharacterStat.FATIGUE, 0.7f);
        startSleep(true);
    }

    /** Tests only: the pose she sleeps in on the floor ("" for the old sit). */
    static void setFloorSleepForTests(String action) {
        floorSleepAction = action;
    }

    private void steerSleep() {
        holdOnCouch();
        if (floorPose && !floorSleepAction.isEmpty()) {
            // A hit reaction or anything else may clear it: set again.
            if (!floorSleepAction.equals(her.getVariableString("PerformingAction"))) her.setVariable("PerformingAction", floorSleepAction);
            if (!her.getVariableBoolean("IsPerformingAnAction")) her.setVariable("IsPerformingAnAction", true);
            notDownSeconds = 0;
            return;
        }
        // Lying still; keepSleeping (before the reflexes) watches for what wakes her. Asleep but still standing
        // (2026-12-14: asleep upright in a closet after a failed climb onto a bed): sat down again, her
        // animation set up first, every 5 s while it has not taken.
        if (her.isSitOnGround()) {
            notDownSeconds = 0;
            return;
        }
        if ((notDownSeconds += her.careFrameSeconds()) < 3.0f) return;
        notDownSeconds = -2.0f;
        System.out.println("[LLMNPC] care: asleep but standing: down onto the floor again ("
            + her.rebuildAnimation() + ")");
        her.reportEvent("EventSitOnGround");
    }

    private float notDownSeconds;

    private void wake(String why) {
        morningAfter(why);
        wokenAt = NpcDowned.hours();
        her.setForceWakeUpTime(-1.0f);
        her.setAsleep(false);
        finishSleep("woke=" + why, why.equals("order") ? null : "woke");
    }

    private void finishSleep(String what, String result) {
        job = Job.NONE;
        bedTries = 0;
        notDownSeconds = 0;
        endFloorPose();
        offCouch();
        if (her.isSitOnGround()) {
            her.setSitOnGround(false);
        }
        report = what;
        System.out.println("[LLMNPC] " + what);
        if (result != null) {
            finish(result);
        }
    }

    private boolean quietAround() {
        return zombieNear() == null;
    }

    /** Asleep she sees nothing (the engine skips her sight), so near is near, seen or not. */
    private IsoZombie zombieNear() {
        IsoZombie found = null;
        for (IsoZombie zombie : her.getCell().getZombieList()) {
            if (zombie.isDead() || OtherNpcs.is(zombie) || Math.abs(zombie.getZ() - her.getZ()) > 0.75f) continue;
            float gap = her.DistTo(zombie);
            if (gap <= WAKE_ZOMBIE_TILES || (gap <= WAKE_HUNTED_TILES && zombie.getTarget() == her)) {
                found = zombie;
                break;
            }
        }
        return found;
    }

    // ---------------------------------------------------------------- equipment

    private HandWeapon bestMelee() {
        HandWeapon best = null;
        double bestScore = -1;
        for (InventoryItem candidate : her.careItems()) {
            if (!(candidate instanceof HandWeapon weapon) || weapon.isRanged() || weapon.isBroken()) continue;
            if (weapon.getMaxDamage() <= 0) continue;   // not really a weapon (a pan's 0, a pencil)
            double condition = weapon.getConditionMax() > 0 ? (double) weapon.getCondition() / weapon.getConditionMax() : 1;
            double score = (weapon.getMinDamage() + weapon.getMaxDamage()) / 2 * (0.5 + 0.5 * condition);
            if (score > bestScore) {
                bestScore = score;
                best = weapon;
            }
        }
        return best;
    }

    private HandWeapon bestGun() {
        HandWeapon best = null;
        for (InventoryItem candidate : her.careItems()) {
            if (candidate instanceof HandWeapon weapon && weapon.isRanged() && !weapon.isBroken()
                    && (best == null || weapon.getCurrentAmmoCount() > best.getCurrentAmmoCount())) {
                best = weapon;
            }
        }
        return best;
    }

    boolean carriesGun() {
        return bestGun() != null;
    }

    /** Her gun or her best melee weapon in hand, with no word to her brain and no stop to what she does. */
    String holdKind(boolean gun) {
        HandWeapon chosen = gun ? bestGun() : bestMelee();
        if (chosen == null) return "none";
        if (her.getPrimaryHandItem() != chosen) {
            hold(chosen);
            her.resetEquippedHandsModels();
            System.out.println("[LLMNPC] hands: " + (gun ? "gun" : "melee") + " by the menu switch, " + chosen.getDisplayName());
        }
        return gun ? "gun" : "melee";
    }

    private void hold(InventoryItem chosen) {
        calmSeconds = 0;        // taken up on purpose (an order, the menu switch, danger): it stays out a while
        if (chosen == rested) {
            offBack(rested);
            rested = null;
        }
        // A lit flashlight keeps her off hand when the weapon can be held in one (a bat); a rifle takes both.
        boolean lightStays = lit != null && her.getSecondaryHandItem() == lit
            && chosen instanceof HandWeapon one && !one.isRequiresEquippedBothHands();
        if (lightStays) {
            her.setPrimaryHandItem(chosen);
        } else if (chosen instanceof HandWeapon weapon && (weapon.isTwoHandWeapon() || weapon.isRequiresEquippedBothHands())) {
            her.setPrimaryHandItem(chosen);
            her.setSecondaryHandItem(chosen);
        } else {
            her.setPrimaryHandItem(chosen);
            if (her.getSecondaryHandItem() == chosen || her.getSecondaryHandItem() instanceof HandWeapon) {
                her.setSecondaryHandItem(null);
            }
        }
        her.resetEquippedHandsModels();
    }

    // ---------------------------------------------------------------- common

    private void startAnimation(String action, String eatType, String soundName) {
        animating = true;
        putAway(action.toLowerCase());      // a weapon in her hands holds her arms: no bite, sip or drag showed
        her.setHideWeaponModel(true);
        her.setVariable("PerformingAction", action);
        if (eatType != null && !eatType.isEmpty()) {
            her.setVariable("FoodType", eatType);
        }
        her.setVariable("IsPerformingAnAction", true);
        stopSound();
        try {
            sound = her.playSound(soundName);
        } catch (RuntimeException exc) {
            sound = 0;
        }
    }

    private void stopAnimation() {
        stopSound();
        if (animating) {
            animating = false;
            her.setHideWeaponModel(false);
            her.clearVariable("PerformingAction");
            her.clearVariable("FoodType");
            her.setVariable("IsPerformingAnAction", false);
        }
    }

    private void stopSound() {
        if (sound != 0) {
            her.stopOrTriggerSound(sound);
            sound = 0;
        }
    }

    private void end(String result, String what) {
        stopAnimation();
        job = Job.NONE;
        item = null;
        tap = null;
        walking = false;
        if (!what.isEmpty()) {
            report = what;
            System.out.println("[LLMNPC] care: " + what);
        } else {
            report = result;
        }
        finish(result);
    }

    private void finish(String result) {
        if (reflex) {
            reflex = false;
            her.careResumeOrder();
        } else {
            her.careResult(result);
        }
    }

    private float gapTo(IsoGridSquare square) {
        return (float) Math.hypot(square.getX() + 0.5f - her.getX(), square.getY() + 0.5f - her.getY());
    }

    /**
     * How she feels in her body, for her portrait (2026-11-09/12): "hurt" for wounds that matter
     * (bleeding, a bite, health under 50), "uneasy" for hunger, thirst, any pain or health under 80,
     * "low" when unhappy, stressed, panicking or bored, else "good".
     */
    public String feeling() {
        var body = her.getBodyDamage();
        if (body == null) return "";
        float health = body.getOverallBodyHealth();
        boolean bitten = false;
        var parts = body.getBodyParts();
        for (int i = 0; i < parts.size(); i++) {
            if (parts.get(i).bitten()) {
                bitten = true;
                break;
            }
        }
        if (body.getNumPartsBleeding() > 0 || bitten || health < 50) return "hurt";
        if (level(MoodleType.HUNGRY) >= THIRSTY_LEVEL || level(MoodleType.THIRST) >= THIRSTY_LEVEL
            || level(MoodleType.PAIN) >= 1 || health < 80) return "uneasy";
        if (level(MoodleType.UNHAPPY) >= 1 || level(MoodleType.STRESS) >= 1 || level(MoodleType.PANIC) >= 1
            || level(MoodleType.BORED) >= 2) return "low";
        return "good";
    }

    private int level(MoodleType type) {
        return her.getMoodles() == null ? 0 : her.getMoodles().getMoodleLevel(type);
    }

    // While she sleeps as he sleeps, only her tiredness moves (2026-12-13: hours skipped in his sleep should
    // not leave her starving, so he needn't worry about her food). Held only from getting worse.
    static final CharacterStat[] HELD_WHILE_HE_SLEEPS = { CharacterStat.HUNGER, CharacterStat.THIRST,
        CharacterStat.BOREDOM, CharacterStat.UNHAPPINESS, CharacterStat.STRESS, CharacterStat.NICOTINE_WITHDRAWAL };
    private float[] heldNeeds;

    /** After the game's own update each frame: her needs as they were when both of them were asleep. */
    void holdNeedsWhileHeSleeps() {
        zombie.characters.IsoPlayer him = zombie.characters.IsoPlayer.players[0];
        if (!her.isAsleep() || him == null || him == her || !him.isAsleep()) {
            heldNeeds = null;
            return;
        }
        if (heldNeeds == null) {
            heldNeeds = new float[HELD_WHILE_HE_SLEEPS.length];
            for (int i = 0; i < heldNeeds.length; i++) heldNeeds[i] = stat(HELD_WHILE_HE_SLEEPS[i]);
            System.out.println("[LLMNPC] care: both asleep: her needs held (hunger " + String.format("%.2f", heldNeeds[0])
                + ", thirst " + String.format("%.2f", heldNeeds[1]) + ")");
            return;
        }
        for (int i = 0; i < heldNeeds.length; i++) {
            float now = stat(HELD_WHILE_HE_SLEEPS[i]);
            if (now > heldNeeds[i]) her.getStats().set(HELD_WHILE_HE_SLEEPS[i], heldNeeds[i]);
            else heldNeeds[i] = now;
        }
    }

    private float stat(CharacterStat stat) {
        return her.getStats().get(stat);
    }

    private final java.util.Set<String> told = new java.util.HashSet<>();

    /** Logged once per place and kind, with where it came from. */
    private void failed(String where, RuntimeException exc) {
        lastError = exc.toString();
        if (told.add(where + exc)) {
            StringBuilder trace = new StringBuilder();
            StackTraceElement[] stack = exc.getStackTrace();
            for (int i = 0; i < Math.min(8, stack.length); i++) trace.append(" <- ").append(stack[i]);
            System.out.println("[LLMNPC] care " + where + " failed: " + exc + trace);
        }
    }

    String error() {
        return lastError;
    }
}
