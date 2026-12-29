package llmnpc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.characters.IsoGameCharacter;
import zombie.inventory.ItemContainer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.LosUtil;
import zombie.iso.RoomDef;
import zombie.iso.objects.IsoDeadBody;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;
import zombie.vehicles.BaseVehicle;

/**
 * What is around her besides zombies, for the brain: buildings, doors, containers, bodies
 * and vehicles. One entry per thing, "kind|key|label|x|y|z|sight|state|facts", joined by ';'.
 * facts is "name=value,name=value" (vehicles: model, colour; buildings: rooms, floors, area,
 * width, depth), for the brain's library; values never hold '|', ';', ',' or '='.
 * Kinds: B building, D door, C container, K dead body, V vehicle. sight is 1 when the line
 * from her square to the thing's square is clear. Labels never hold '|' or ';'.
 *
 * Rebuilt at most once a second: a square scan of a few hundred squares is cheap, but the
 * state file is written several times a second.
 */
final class Surroundings {
    static final float BUILDING_RANGE = 30f;
    static final int BUILDING_STEP = 3;
    static final int DOOR_RANGE = 8;
    static final int CONTAINER_RANGE = 6;
    static final int BODY_RANGE = 10;
    static final float VEHICLE_RANGE = 20f;
    static final int MAX_CONTAINERS = 10;
    static final int MAX_BODIES = 6;
    static final int MAX_DOORS = 6;
    static final int GROUND_RANGE = 8;
    static final int MAX_WINDOWS = 6;
    static final int ANIMAL_RANGE = 20;
    static final int MAX_ANIMALS = 8;
    static final int WATER_RANGE = 20;
    static final int MAX_GROUND = 12;
    static final int FUEL_RANGE = 15;
    static final int MAX_FUEL = 4;
    static final long REFRESH_MS = 1000;

    private final Map<Long, int[]> entries = new HashMap<>();   // building id -> a square inside
    private String last = "";
    private long lastAt = 0;
    // The square the player points at as he speaks (right-click or mouse): its containers are listed
    // whatever the caps, so "this one" is always something she knows. A kitchen of counters filled the
    // ten nearest and the medicine cabinet under his mouse was not among them (2026-11-14).
    private int attendX, attendY, attendZ;
    private long attendUntil = 0;
    static final long ATTEND_MS = 60_000;

    void attend(int x, int y, int z) {
        attendX = x;
        attendY = y;
        attendZ = z;
        attendUntil = System.currentTimeMillis() + ATTEND_MS;
        lastAt = 0;   // the next scan, at once
    }

    private record Found(float distance, String text) {}

    String scan(IsoGameCharacter her, IsoGameCharacter player) {
        long now = System.currentTimeMillis();
        if (now - lastAt < REFRESH_MS) {
            return last;
        }
        lastAt = now;
        last = build(her, player);
        return last;
    }

    private String build(IsoGameCharacter her, IsoGameCharacter player) {
        IsoCell cell = her.getCell();
        IsoGridSquare mine = her.getCurrentSquare();
        if (cell == null || mine == null) {
            return "";
        }
        viewer = player instanceof zombie.characters.IsoPlayer p ? p : null;
        covered.clear();
        StringBuilder out = new StringBuilder();
        Sight sight = (x, y, z) -> {
            IsoGridSquare there = cell.getGridSquare(x, y, z);
            if (there == null) return false;
            if (sees(cell, mine, there, false)) return true;
            // A bench, a tree or a wall fills its own square, and the line to that square counts it
            // as in the way. Seen means the line reaches the square in front of it.
            int sx = Integer.signum(mine.getX() - x), sy = Integer.signum(mine.getY() - y);
            IsoGridSquare front = cell.getGridSquare(x + sx, y + sy, z);
            return front != null && front != mine && sees(cell, mine, front, false);
        };
        // Each part on its own: one failure costs that part of one scan, never the rest.
        long began = System.nanoTime();
        guarded("buildings", () -> buildings(cell, her, player, out, sight));
        long took = (System.nanoTime() - began) / 1_000_000;
        if (took > slowestBuildings) {
            slowestBuildings = took;
            System.out.println("[LLMNPC] buildings scan took " + took + " ms (slowest so far)");
        }
        int x0 = mine.getX(), y0 = mine.getY(), z0 = mine.getZ();
        List<Found> doors = new ArrayList<>(), boxes = new ArrayList<>(), bodies = new ArrayList<>(),
            windows = new ArrayList<>();
        int reach = Math.max(DOOR_RANGE, Math.max(CONTAINER_RANGE, BODY_RANGE));
        guarded("squares", () -> squares(cell, mine, x0, y0, z0, reach, doors, boxes, bodies, windows));
        if (System.currentTimeMillis() < attendUntil) {
            IsoGridSquare spot = cell.getGridSquare(attendX, attendY, attendZ);
            if (spot != null) {
                List<Found> d2 = new ArrayList<>(), b2 = new ArrayList<>(), w2 = new ArrayList<>();
                guarded("attention", () -> objects(cell, mine, spot, 0f, d2, b2, w2));
                for (Found f : b2) boxes.add(new Found(-1f, f.text));   // first, past the cap
                for (Found f : d2) doors.add(new Found(-1f, f.text));
                for (Found f : w2) windows.add(new Found(-1f, f.text));
            }
        }
        append(out, doors, MAX_DOORS);
        append(out, windows, MAX_WINDOWS);
        append(out, boxes, MAX_CONTAINERS);
        append(out, bodies, MAX_BODIES);
        List<Found> ground = new ArrayList<>();
        guarded("ground", () -> ground(cell, mine, x0, y0, z0, sight, ground));
        append(out, ground, MAX_GROUND);
        guarded("animals", () -> animals(cell, mine, out, sight));
        guarded("water", () -> water(cell, mine, out, sight));
        guarded("fuel", () -> fuel(cell, mine, out, sight, her));
        guarded("vehicles", () -> vehicles(cell, her, player, mine, out));
        long started = System.nanoTime();
        // Shared view: with the player close on her floor, named things are looked for around him (what
        // he sees and talks about), not only around her (the gnome 23 tiles off, 2026-11-14).
        IsoGridSquare propsCentre = player != null && player.getCurrentSquare() != null && player != her
            && player.getCurrentSquare().getZ() == mine.getZ()
            && Math.hypot(player.getX() - her.getX(), player.getY() - her.getY()) <= SHARE_TILES
            ? player.getCurrentSquare() : mine;
        guarded("props", () -> Props.scan(cell, propsCentre, out, sight));
        long ms = (System.nanoTime() - started) / 1_000_000;
        if (ms > slowestProps) {
            slowestProps = ms;
            System.out.println("[LLMNPC] props scan took " + ms + " ms (slowest so far)");
        }
        coverage = String.join(",", covered);
        return out.toString();
    }

    /** Items lying on the ground she can see: one entry per kind of item per square, with a count. */
    private void ground(IsoCell cell, IsoGridSquare mine, int x0, int y0, int z0, Sight sight, List<Found> out) {
        for (int x = x0 - GROUND_RANGE; x <= x0 + GROUND_RANGE; x++) {
            for (int y = y0 - GROUND_RANGE; y <= y0 + GROUND_RANGE; y++) {
                IsoGridSquare square = cell.getGridSquare(x, y, z0);
                if (square == null || square.getWorldObjects().isEmpty()) {
                    continue;
                }
                float gap = (float) Math.hypot(x - x0, y - y0);
                if (gap > GROUND_RANGE || !(square == mine || sees(cell, mine, square, false))) {
                    continue;
                }
                Map<String, List<zombie.inventory.InventoryItem>> kinds = new java.util.LinkedHashMap<>();
                for (var thing : square.getWorldObjects()) {
                    var item = thing.getItem();
                    if (item != null && item.getFullType() != null) {
                        kinds.computeIfAbsent(item.getFullType(), k -> new ArrayList<>()).add(item);
                    }
                }
                // Items on a counter or a table are world items too, lifted off the floor.
                String where = "on the floor";
                for (var thing : square.getWorldObjects()) {
                    if (thing.getOffZ() > 0.05f) {
                        where = "on " + surfaceOf(square);
                        break;
                    }
                }
                for (var kind : kinds.entrySet()) {
                    var first = kind.getValue().get(0);
                    StringBuilder facts = new StringBuilder();
                    if (kind.getValue().size() > 1) fact(facts, "count", String.valueOf(kind.getValue().size()));
                    fact(facts, "kind", NpcHands.kindOf(first));
                    // A bag lying there can be searched where it lies, as the player can (2026-12-28).
                    if (first instanceof zombie.inventory.types.InventoryContainer) fact(facts, "container", "yes");
                    placeFacts(facts, square);
                    String name = (first.getDisplayName() == null ? kind.getKey() : first.getDisplayName()) + NpcHands.freshness(first);
                    out.add(new Found(gap, entry("I", "i" + x + "_" + y + "_" + z0 + "_" + kind.getKey(),
                        name.replaceAll("[|;,=]", " "), x + 0.5f, y + 0.5f, z0, true, where, facts.toString())));
                }
            }
        }
    }

    /** What an item lifted off the floor stands on: the square's container ("the counter") or a table. */
    private static String surfaceOf(IsoGridSquare square) {
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            var object = objects.get(i);
            // A wall cupboard hangs over the counter on the same square: the kettle stands on the counter.
            if (object.getContainerCount() > 0 && object.getContainerByIndex(0) != null
                    && object.getContainerByIndex(0).getType() != null
                    && !object.getContainerByIndex(0).getType().equals("overhead")) {
                return "the " + label(object.getContainerByIndex(0).getType());
            }
        }
        return "a table or shelf";
    }

    /** The game's animal types as people say them: "rabdoe" is a rabbit, "cockerel" a chicken. */
    private static final Map<String, String> ANIMALS = Map.ofEntries(
        Map.entry("boar", "pig"), Map.entry("sow", "pig"), Map.entry("piglet", "piglet"),
        Map.entry("buck", "deer"), Map.entry("doe", "deer"), Map.entry("fawn", "fawn"),
        Map.entry("bull", "bull"), Map.entry("cow", "cow"), Map.entry("cowcalf", "calf"),
        Map.entry("chick", "chick"), Map.entry("cockerel", "rooster"), Map.entry("hen", "chicken"),
        Map.entry("ewe", "sheep"), Map.entry("lamb", "lamb"), Map.entry("ram", "sheep"),
        Map.entry("gobblers", "turkey"), Map.entry("turkeyhen", "turkey"), Map.entry("turkeypoult", "turkey chick"),
        Map.entry("mouse", "mouse"), Map.entry("mousefemale", "mouse"), Map.entry("mousepups", "mouse"),
        Map.entry("rat", "rat"), Map.entry("ratfemale", "rat"), Map.entry("ratbaby", "rat"),
        Map.entry("rabbuck", "rabbit"), Map.entry("rabdoe", "rabbit"), Map.entry("rabkitten", "rabbit"),
        Map.entry("raccoonboar", "raccoon"), Map.entry("raccoonsow", "raccoon"), Map.entry("raccoonkit", "raccoon"));

    /** Living animals she or the player can see, as O entries keyed by the animal. */
    private void animals(IsoCell cell, IsoGridSquare mine, StringBuilder out, Sight sight) {
        List<Found> found = new ArrayList<>();
        for (var animal : cell.getAnimals()) {
            if (animal == null || animal.isDead() || (int) animal.getZ() != mine.getZ()) continue;
            float gap = (float) Math.hypot(animal.getX() - mine.getX(), animal.getY() - mine.getY());
            if (gap > ANIMAL_RANGE) continue;
            String type = animal.getAnimalType() == null ? "animal" : animal.getAnimalType().toLowerCase();
            StringBuilder facts = new StringBuilder();
            fact(facts, "kind", animal.isWild() ? "wild animal" : "animal");
            boolean seen = sight.clear((int) animal.getX(), (int) animal.getY(), (int) animal.getZ());
            found.add(new Found(gap, entry("O", "oanimal" + animal.getOnlineID() + "_" + System.identityHashCode(animal),
                ANIMALS.getOrDefault(type, type), animal.getX(), animal.getY(), animal.getZ(), seen, "", facts.toString())));
        }
        append(out, found, MAX_ANIMALS);
    }

    /** The nearest water she can see (a river, a lake, a pond) and how much of it is around. */
    private void water(IsoCell cell, IsoGridSquare mine, StringBuilder out, Sight sight) {
        IsoGridSquare nearest = null;
        float best = Float.MAX_VALUE;
        int tiles = 0;
        for (int x = mine.getX() - WATER_RANGE; x <= mine.getX() + WATER_RANGE; x++) {
            for (int y = mine.getY() - WATER_RANGE; y <= mine.getY() + WATER_RANGE; y++) {
                IsoGridSquare square = cell.getGridSquare(x, y, 0);
                if (square == null || !square.isWaterSquare()) continue;
                float gap = (float) Math.hypot(x - mine.getX(), y - mine.getY());
                if (gap > WATER_RANGE) continue;
                tiles++;
                if (gap < best && sight.clear(x, y, 0)) {
                    best = gap;
                    nearest = square;
                }
            }
        }
        if (nearest == null) return;
        StringBuilder facts = new StringBuilder();
        fact(facts, "kind", tiles >= 60 ? "a river or a lake" : tiles >= 10 ? "a pond or a stream" : "a little water");
        // Only the part of it within 20 tiles counts: the Ohio River, 13 tiles off, was 20 to 150 tiles of
        // water and read "a pond or a stream" (2026-11-07).
        // The key moves only in steps of 10 tiles, so the same river keeps its handle as she walks along it.
        out.append(entry("O", "owater_" + nearest.getX() / 10 + "_" + nearest.getY() / 10, "water",
            nearest.getX() + 0.5f, nearest.getY() + 0.5f, 0, true, "", facts.toString()));
    }

    /**
     * Gas pumps and generators near her, as O entries keyed by their square ("ogaspump_x_y_z"), with the fuel they
     * hold: for siphoning and refuelling (job list, 2026-11-25). Listed here, not as named things.
     */
    private void fuel(IsoCell cell, IsoGridSquare mine, StringBuilder out, Sight sight, IsoGameCharacter her) {
        List<Found> found = new ArrayList<>();
        int z = mine.getZ();
        for (int x = mine.getX() - FUEL_RANGE; x <= mine.getX() + FUEL_RANGE; x++) {
            for (int y = mine.getY() - FUEL_RANGE; y <= mine.getY() + FUEL_RANGE; y++) {
                IsoGridSquare square = cell.getGridSquare(x, y, z);
                if (square == null) continue;
                float gap = (float) Math.hypot(x - mine.getX(), y - mine.getY());
                if (gap > FUEL_RANGE) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject object = objects.get(i);
                    StringBuilder facts = new StringBuilder();
                    if (object instanceof zombie.iso.objects.IsoGenerator g) {
                        fact(facts, "fuel", Math.round(g.getFuelPercentage()) + "%");
                        fact(facts, "condition", g.getCondition() + "%");
                        fact(facts, "connected", g.isConnected() ? "yes" : "no");
                        // Whether she can hook it up herself (2026-12-23: knowing how, she still answered that
                        // she would need the manual: nothing told her that she knew).
                        if (!g.isConnected()) {
                            fact(facts, "wiring", her.getPerkLevel(zombie.characters.skills.PerkFactory.Perks.Electricity) >= 3
                                || her.isRecipeActuallyKnown("Generator") ? "known" : "unknown");
                        }
                        found.add(new Found(gap, entry("O", "ogenerator_" + x + "_" + y + "_" + z, "generator", x + 0.5f,
                            y + 0.5f, z, sight.clear(x, y, z), g.isActivated() ? "running" : "off", facts.toString())));
                    } else if (object instanceof zombie.iso.objects.IsoFire) {
                        // A fire near her (2026-12-14: the food she left burned and nearly killed them both).
                        found.add(new Found(gap, entry("O", "ofire_" + x + "_" + y + "_" + z, "fire", x + 0.5f,
                            y + 0.5f, z, sight.clear(x, y, z), "burning", "")));
                    } else if (isPump(object)) {
                        fact(facts, "fuel", pumpFuel(object));
                        found.add(new Found(gap, entry("O", "ogaspump_" + x + "_" + y + "_" + z, "gas pump", x + 0.5f,
                            y + 0.5f, z, sight.clear(x, y, z), "", facts.toString())));
                    }
                }
            }
        }
        append(out, found, MAX_FUEL);
    }

    static boolean isPump(IsoObject object) {
        return object.getSprite() != null && object.getSprite().getProperties() != null
            && object.getSprite().getProperties().has(zombie.core.properties.IsoPropertyType.FUEL_AMOUNT);
    }

    /** What a pump holds, read without the game's own first look (getPipedFuelAmount): that one rolls the amount and
     * may put up an "out of gas" sign, and is left to the pump's first use, as for the player. */
    static String pumpFuel(IsoObject pump) {
        if (zombie.SandboxOptions.getInstance().fuelStationGasInfinite.getValue()) return "plenty";
        Object amount = pump.hasModData() ? pump.getModData().rawget(zombie.core.properties.IsoPropertyType.FUEL_AMOUNT.getName()) : null;
        if (amount instanceof Number n) return n.doubleValue() > 0 ? "some left" : "none left";
        boolean power = zombie.SandboxOptions.getInstance().allowExteriorGenerator.getValue() && pump.getSquare().haveElectricity()
            || pump.hasGridPower();
        return power ? "untried" : "none (no power)";
    }

    /** Whether she has a clear line to a square. */
    interface Sight {
        boolean clear(int x, int y, int z);
    }

    private long slowestProps = 0;
    private long slowestBuildings = 0;

    private final java.util.Set<String> reported = new java.util.HashSet<>();

    /** The parts of the last scan that finished: "buildings,squares,ground,...". A part that failed
     * lists nothing, and the brain must not read that as everything in it gone. */
    private final java.util.LinkedHashSet<String> covered = new java.util.LinkedHashSet<>();
    private String coverage = "";

    String coverage() {
        return coverage;
    }

    private void guarded(String part, Runnable work) {
        try {
            work.run();
            covered.add(part);
        } catch (RuntimeException exc) {
            if (reported.add(part + exc)) {
                System.out.println("[LLMNPC] surroundings " + part + " failed: " + exc);
                exc.printStackTrace(System.out);
            }
        }
    }

    private void squares(IsoCell cell, IsoGridSquare mine, int x0, int y0, int z0, int reach,
                         List<Found> doors, List<Found> boxes, List<Found> bodies, List<Found> windows) {
        for (int x = x0 - reach; x <= x0 + reach; x++) {
            for (int y = y0 - reach; y <= y0 + reach; y++) {
                IsoGridSquare square = cell.getGridSquare(x, y, z0);
                if (square == null) {
                    continue;
                }
                float gap = (float) Math.hypot(x - x0, y - y0);
                if (gap <= DOOR_RANGE || gap <= CONTAINER_RANGE) {
                    objects(cell, mine, square, gap, doors, boxes, windows);
                }
                if (gap <= BODY_RANGE) {
                    var still = square.getStaticMovingObjects();
                    int nth = 0;
                    for (int i = 0; i < still.size(); i++) {
                        IsoMovingObject thing = still.get(i);
                        if (thing instanceof IsoDeadBody body && !body.isAnimal()) {
                            String label = body.isZombie() ? "dead zombie" : "dead body";
                            // Keyed by where it lies, not by the object: a fresh body is replaced once it
                            // settles, and an object key then named nothing ("it is gone", 2026-11-14).
                            bodies.add(new Found(gap, entry("K", bodyKey(square, ++nth), label,
                                body.getX(), body.getY(), body.getZ(), sees(cell, mine, square, false), "")));
                        } else if (thing instanceof IsoDeadBody carcass && !carcass.isAnimalSkeleton()) {
                            // An animal carcass (one she killed, to butcher): she could not see it, and would
                            // not butcher what she did not know was there (2026-11-25).
                            String type = carcass.getAnimalType() == null ? "animal" : carcass.getAnimalType().toLowerCase();
                            StringBuilder facts = new StringBuilder();
                            fact(facts, "kind", carcass.hasAnimalParts() ? "animal carcass, not yet butchered" : "animal carcass, butchered");
                            bodies.add(new Found(gap, entry("O", "oanimaldead" + bodyKey(square, ++nth), "dead " + ANIMALS.getOrDefault(type, type),
                                carcass.getX(), carcass.getY(), carcass.getZ(), sees(cell, mine, square, false), "", facts.toString())));
                        }
                    }
                }
            }
        }
    }

    private void objects(IsoCell cell, IsoGridSquare mine, IsoGridSquare square, float gap,
                         List<Found> doors, List<Found> boxes, List<Found> windows) {
        // Keys name what the thing is, not its place in the square's object list: an
        // index would slide onto another object when something on the square changes.
        String spot = square.getX() + "_" + square.getY() + "_" + square.getZ() + "_";
        Map<String, Integer> seen = new HashMap<>();
        // B42's PZArrayList refuses iterator(): index loops only.
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            IsoObject object = objects.get(i);
            if (gap <= DOOR_RANGE && (object instanceof IsoDoor || object instanceof IsoThumpable t && t.isDoor())) {
                boolean open = object instanceof IsoDoor door ? door.IsOpen() : ((IsoThumpable) object).IsOpen();
                boolean locked = !open && (object instanceof IsoDoor door ? door.isLocked() || door.isLockedByKey()
                    : ((IsoThumpable) object).isLocked() || ((IsoThumpable) object).isLockedByKey() || ((IsoThumpable) object).isLockedByPadlock());
                boolean barricaded = object instanceof IsoDoor door ? door.isBarricaded() : ((IsoThumpable) object).isBarricaded();
                String key = spot + "door" + seen.merge("door", 1, Integer::sum);
                doors.add(new Found(gap, entry("D", "d" + key, "door", square.getX() + 0.5f, square.getY() + 0.5f,
                    square.getZ(), sees(cell, mine, square, true),
                    (open ? "open" : locked ? "closed and locked" : "closed") + (barricaded ? " and boarded up" : ""))));
                continue;
            }
            if (gap <= DOOR_RANGE && (object instanceof zombie.iso.objects.IsoWindow
                    || object instanceof IsoThumpable w && w.isWindow())) {
                String key = spot + "window" + seen.merge("window", 1, Integer::sum);
                windows.add(new Found(gap, entry("D", "d" + key, "window", square.getX() + 0.5f, square.getY() + 0.5f,
                    square.getZ(), sees(cell, mine, square, true), windowState(object))));
                continue;
            }
            if (gap > CONTAINER_RANGE || object.getContainerCount() == 0) {
                continue;
            }
            // A fridge holds a fridge and a freezer: one entry, named for the first.
            ItemContainer first = object.getContainerByIndex(0);
            if (first == null || first.getType() == null) {
                continue;
            }
            // A two-tile dumpster is two containers to the game, one thing to her: listed once, at the
            // part the game anchors it by, with both parts' contents (test, 2026-11-07).
            List<IsoObject> parts = partsOf(cell, object);
            if (!parts.isEmpty() && parts.get(0) != object) {
                continue;
            }
            String key = spot + first.getType() + seen.merge(first.getType(), 1, Integer::sum);
            String state = "";
            StringBuilder facts = new StringBuilder();
            String who = searchedBy(object);
            List<IsoObject> whole = parts.isEmpty() ? List.of(object) : parts;
            for (IsoObject part : whole) {
                if (who.isEmpty()) who = searchedBy(part);
            }
            if (!who.isEmpty()) {
                // What is inside is known once someone has looked: the player in the loot window, or
                // she while looting. Before that she cannot know (missing-sense check, 2026-11-06).
                List<zombie.inventory.InventoryItem> inside = new ArrayList<>();
                for (IsoObject part : whole) inside.addAll(NpcHands.contents(part));
                state = "searched by " + who + (inside.isEmpty() ? ", empty" : "");
                fact(facts, "holds", NpcHands.summary(inside, 20));
            }
            String tile = object.getSprite() == null ? null : Props.anchorOf(object.getSprite()).getName();
            // A colour in the game's own name wins, as for other things: an "Orange Dumpster" measured brown.
            String[] named = Props.name(object, false);
            String colour = named != null ? Props.colourInName(named[0]) : null;
            if (colour == null && tile != null) colour = Props.colourOf(tile);
            fact(facts, "colour", colour);     // "is it yellow?" about a bin had no colour to go on
            String heat = heatFacts(object, facts);
            if (heat != null) state = heat + (state.isEmpty() ? "" : ", " + state);
            placeFacts(facts, square);
            boxes.add(new Found(gap, entry("C", "c" + key, label(first.getType()), square.getX() + 0.5f,
                square.getY() + 0.5f, square.getZ(), sees(cell, mine, square, false), state, facts.toString())));
        }
    }

    /**
     * A stove, microwave, barbecue, fireplace or campfire: "on" or "off", and while it is on what is in it and how far
     * along it is (2026-12-14: she left mutton in an oven that stayed on and could not tell; told "you left the
     * pork in the oven", she argued). Null for anything else.
     */
    static String heatFacts(IsoObject object, StringBuilder facts) {
        boolean on;
        ItemContainer box = object.getContainer();
        if (object instanceof zombie.iso.objects.IsoStove stove) {
            on = stove.Activated();
        } else if (object instanceof zombie.iso.objects.IsoBarbecue bbq) {
            on = bbq.isLit();
        } else if (object instanceof zombie.iso.objects.IsoFireplace fire) {
            on = fire.isLit();
        } else {
            box = object.getContainerByType("campfire");
            if (box == null) return null;
            on = box.getTemperature() > 1.6f;
        }
        if (on && box != null) {
            List<String> inside = new ArrayList<>();
            for (int i = 0; i < box.getItems().size() && inside.size() < 6; i++) {
                zombie.inventory.InventoryItem item = box.getItems().get(i);
                inside.add(item.getDisplayName() + " " + cookState(item));
            }
            fact(facts, "cooking", inside.isEmpty() ? "nothing in it" : String.join(" / ", inside));
        }
        return on ? "on" : "off";
    }

    /** How far along a thing on the heat is, in words. */
    static String cookState(zombie.inventory.InventoryItem item) {
        if (item.isBurnt()) return "(burnt)";
        if (!item.isCookable()) return "(warming)";
        float burnAt = item.getMinutesToBurn(), cookAt = item.getMinutesToCook(), at = item.getCookingTime();
        if (item.isCooked() && burnAt > 0 && at >= cookAt + (burnAt - cookAt) * 0.6f) return "(cooked and starting to burn: take it out)";
        if (item.isCooked()) return "(cooked: ready to take out)";
        if (item instanceof zombie.inventory.types.Food food && food.isFrozen()) return "(thawing)";
        return "(cooking)";
    }

    /**
     * Someone really opened it: the bridge marks a container when the player clicks it in the loot
     * window or takes something out of it. The game's own "explored" flag is no use: it is set
     * when the loot window picks a container, which it does by itself as the player walks past,
     * and every container read "searched" (held-out test, 2026-11-06).
     */
    /**
     * The tiles of a multi-tile object that hold containers, the anchor part first; empty for a
     * one-tile object. Found from the sprite grid, so two dumpsters side by side stay two.
     */
    static List<IsoObject> partsOf(IsoCell cell, IsoObject object) {
        var sprite = object.getSprite();
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        IsoGridSquare square = object.getSquare();
        if (grid == null || square == null || grid.getSpriteCount() < 2) return List.of();
        int ax = square.getX() - grid.getSpriteGridPosX(sprite), ay = square.getY() - grid.getSpriteGridPosY(sprite);
        List<IsoObject> parts = new ArrayList<>();
        IsoObject anchor = null;
        for (int gx = 0; gx < grid.getWidth(); gx++) {
            for (int gy = 0; gy < grid.getHeight(); gy++) {
                var want = grid.getSprite(gx, gy);
                IsoGridSquare there = cell.getGridSquare(ax + gx, ay + gy, square.getZ());
                if (want == null || there == null) continue;
                var objects = there.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject other = objects.get(i);
                    if (other.getSprite() == want && other.getContainerCount() > 0) {
                        if (want == grid.getAnchorSprite()) anchor = other; else parts.add(other);
                    }
                }
            }
        }
        if (anchor == null && !parts.isEmpty()) anchor = parts.remove(0);
        if (anchor != null) parts.add(0, anchor);
        return parts.size() < 2 ? List.of() : parts;
    }

    /** Where a thing is: its room and its building ("room=kitchen,building=b123"), for "the stand's counters". */
    static void placeFacts(StringBuilder facts, IsoGridSquare square) {
        if (square == null) return;
        var room = square.getRoom();
        if (room != null && room.getName() != null) fact(facts, "room", room.getName());
        var def = square.getBuildingDef();
        if (def != null) fact(facts, "building", "b" + def.getID());
    }

    /** "closed", "open", "broken", "boarded up", "locked": what a window looks like from here. */
    static String windowState(IsoObject object) {
        if (object instanceof zombie.iso.objects.IsoWindow window) {
            List<String> bits = new ArrayList<>();
            bits.add(window.IsOpen() ? "open" : "closed");
            if (window.isGlassRemoved()) bits.set(0, "no glass");
            else if (window.isDestroyed() || window.isSmashed()) bits.set(0, "broken");
            if (window.isBarricaded()) bits.add("boarded up");
            // A pane the map fixes shut cannot be pried either (the game: isNotValidForForcing): told as that, not as
            // "locked", which she reads as a job for a crowbar (2026-12-28).
            if (!window.IsOpen() && (window.isLocked() || window.isPermaLocked()) && !window.isSmashed()) {
                bits.add(window.isNotValidForForcing() ? "fixed shut" : "locked");
            }
            return String.join(" and ", bits);
        }
        return object instanceof IsoThumpable t && t.IsOpen() ? "open" : "closed";
    }

    static boolean searched(IsoObject object) {
        return !searchedBy(object).isEmpty();
    }

    /** "you" when she searched it last, "the player" when he did, empty when nobody has. */
    static String searchedBy(IsoObject object) {
        if (!object.hasModData()) return "";
        Object mark = object.getModData().rawget("llmnpcSearched");
        if (mark == null || Boolean.FALSE.equals(mark)) return "";
        return "npc".equals(mark) ? "you" : "the player";
    }

    private void buildings(IsoCell cell, IsoGameCharacter her, IsoGameCharacter player, StringBuilder out, Sight sight) {
        BuildingDef hers = her.getCurrentSquare().getBuildingDef();
        BuildingDef theirs = player != null && player.getCurrentSquare() != null
            ? player.getCurrentSquare().getBuildingDef() : null;
        for (BuildingDef def : nearbyBuildings(cell, her)) {
            float nx = Math.max(def.getX(), Math.min(her.getX(), def.getX2()));
            float ny = Math.max(def.getY(), Math.min(her.getY(), def.getY2()));
            float gap = (float) Math.hypot(nx - her.getX(), ny - her.getY());
            if (gap > BUILDING_RANGE) {
                continue;
            }
            int[] inside = entries.computeIfAbsent(def.getID(), id -> insideSquare(def, her));
            String state = def == hers ? "you are inside" : "";
            if (def == theirs) {
                state = state.isEmpty() ? "the player is inside" : state + ", the player too";
            }
            out.append(entry("B", "b" + def.getID(), kindOf(def), inside[0] + 0.5f, inside[1] + 0.5f, inside[2],
                true, state, buildingFacts(def) + burnFact(cell, def, sight)));
        }
    }

    /** Buildings with a square on her floor's grid within range, sampled every few tiles:
     * the cell's own building list came back empty in B42. */
    private static List<BuildingDef> nearbyBuildings(IsoCell cell, IsoGameCharacter her) {
        Map<Long, BuildingDef> found = new HashMap<>();
        int x0 = (int) her.getX(), y0 = (int) her.getY(), reach = (int) BUILDING_RANGE;
        for (int x = x0 - reach; x <= x0 + reach; x += BUILDING_STEP) {
            for (int y = y0 - reach; y <= y0 + reach; y += BUILDING_STEP) {
                IsoGridSquare square = cell.getGridSquare(x, y, 0);
                BuildingDef def = square == null ? null : square.getBuildingDef();
                if (def != null) {
                    found.putIfAbsent(def.getID(), def);
                }
            }
        }
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine != null && mine.getBuildingDef() != null) {
            found.putIfAbsent(mine.getBuildingDef().getID(), mine.getBuildingDef());
        }
        return new ArrayList<>(found.values());
    }

    /** A square inside the building, near her side of it, for walking into it. Kept, so it stays put. */
    private static int[] insideSquare(BuildingDef def, IsoGameCharacter her) {
        RoomDef best = null;
        double bestGap = Double.MAX_VALUE;
        for (RoomDef room : def.getRooms()) {
            if (room.getZ() != 0) {
                continue;
            }
            double gap = Math.hypot((room.getX() + room.getX2()) / 2.0 - her.getX(),
                (room.getY() + room.getY2()) / 2.0 - her.getY());
            if (gap < bestGap) {
                best = room;
                bestGap = gap;
            }
        }
        if (best == null) {
            return new int[] {(def.getX() + def.getX2()) / 2, (def.getY() + def.getY2()) / 2, 0};
        }
        IsoGridSquare free = best.getFreeSquare();
        if (free != null) {
            return new int[] {free.getX(), free.getY(), free.getZ()};
        }
        return new int[] {(best.getX() + best.getX2()) / 2, (best.getY() + best.getY2()) / 2, best.getZ()};
    }

    static String kindOf(BuildingDef def) {
        List<String> names = new ArrayList<>();
        List<Integer> areas = new ArrayList<>();
        for (RoomDef room : def.getRooms()) {
            names.add(room.getName() == null ? "" : room.getName().toLowerCase());
            areas.add(room.area);
        }
        return kindOf(names, areas);
    }

    /** A shop or other place by its biggest telling room (its storerooms, kitchens and offices only
     * when it has nothing else); "house" for a home, also for one with a small shop or workshop in it.
     * A gas station with a flat upstairs was "house" while any bedroom made a home (2026-11-06). */
    static String kindOf(List<String> names, List<Integer> areas) {
        Map<String, Integer> telling = new HashMap<>(), lesser = new HashMap<>();
        int total = 0, business = 0;
        boolean home = false;
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            int area = Math.max(1, areas.get(i));
            total += area;
            if (HOME.contains(name)) {
                home |= LIVING.contains(name);
            } else if (!name.isEmpty() && !GENERIC.contains(name)) {
                business += area;
                (SIDE_ROOM.matcher(name).find() ? lesser : telling).merge(name, area, Integer::sum);
            }
        }
        for (String first : FIRST) {
            if (telling.containsKey(first) && !(home && business * 4 < total)) {
                return label(first);
            }
        }
        Map<String, Integer> pick = telling.isEmpty() ? lesser : telling;
        String named = pick.entrySet().stream()
            .max(Map.Entry.<String, Integer>comparingByValue()
                .thenComparing(Map.Entry::getKey, java.util.Comparator.reverseOrder()))
            .map(Map.Entry::getKey).orElse(null);
        if (named == null && !home) {
            // A garage, shed or greenhouse on its own.
            int most = 0;
            for (int i = 0; i < names.size(); i++) {
                String name = names.get(i);
                if ((HOME.contains(name) || name.equals("garage")) && areas.get(i) > most) {
                    most = areas.get(i);
                    named = name;
                }
            }
        }
        if (named == null || (home && business * 4 < total)) {
            return home ? "house" : "building";
        }
        return label(named);
    }

    /** What a building is called whatever else is in it: a gas station with a diner and a garage. */
    private static final List<String> FIRST = List.of("gasstore", "fossoil");

    /** Rooms that make a home. */
    private static final java.util.Set<String> LIVING = java.util.Set.of(
        "bedroom", "kidsbedroom", "guestbedroom", "livingroom", "liviingroom", "kitchen");

    /** Rooms any home may have, which never name a building. */
    private static final java.util.Set<String> HOME = java.util.Set.of(
        "bedroom", "kidsbedroom", "guestbedroom", "livingroom", "liviingroom", "kitchen", "emptykitchen",
        "diningroom", "dining", "diningr", "pantry", "sunroom", "porch", "patio", "balcony", "foyer", "nursery",
        "homecinema", "gameroom", "sewingroom", "musicroom", "darkroom", "attic", "garagestorage", "shed",
        "woodshed", "greenhouse", "chickencoop", "pool", "studio", "workshop");

    /** Rooms in every kind of building. */
    private static final java.util.Set<String> GENERIC = java.util.Set.of(
        "bathroom", "hall", "hallway", "empty", "storage", "sttorage", "closet", "garage", "laundry", "basement",
        "basementaccess", "emptyoutside", "outside", "office", "toilet", "stairs", "stairwell", "room", "corridor",
        "all", "main", "roofaccess", "roofstairs", "elevator", "lobby", "catwalk", "tunnel", "vacated", "derelict",
        "security", "maintenance", "janitor", "electricroom", "breakroom", "breakoom", "changeroom", "locker",
        "lockerroom", "meeting", "meetingroom", "waitingroom", "showers", "trash", "garbage", "nogo");

    /** A building's side rooms: named after it only when it has no other. */
    private static final java.util.regex.Pattern SIDE_ROOM = java.util.regex.Pattern.compile(
        "(storage|shipping|kitchen|counter|office|backroom|freezer|coldroom|locker|dining)$");

    /** A dead body's key: its square and its place among the bodies there ("k10283_12816_0_1"). */
    static String bodyKey(IsoGridSquare square, int nth) {
        return "k" + square.getX() + "_" + square.getY() + "_" + square.getZ() + "_" + nth;
    }

    /** A vehicle's key: its saved id, the same after a reload ("v1234"); its object only when it has none. */
    static String vehicleKey(BaseVehicle vehicle) {
        return vehicle.getSqlId() >= 0 ? "v" + vehicle.getSqlId() : "vi" + System.identityHashCode(vehicle);
    }

    private void vehicles(IsoCell cell, IsoGameCharacter her, IsoGameCharacter player, IsoGridSquare mine, StringBuilder out) {
        for (BaseVehicle vehicle : cell.getVehicles()) {
            float gap = (float) Math.hypot(vehicle.getX() - her.getX(), vehicle.getY() - her.getY());
            IsoGridSquare square = vehicle.getSquare();
            if (gap > VEHICLE_RANGE || square == null) {
                continue;
            }
            out.append(entry("V", vehicleKey(vehicle), vehicleLabel(vehicle.getScriptName()),
                vehicle.getX(), vehicle.getY(), vehicle.getZ(), sees(cell, mine, square, false), "",
                joinFacts(vehicleFacts(vehicle), inside(vehicle, her, player))));
        }
    }

    /** Who sits in it: the player (driving or riding) and she herself, for get_in and get_out. */
    private static String inside(BaseVehicle vehicle, IsoGameCharacter her, IsoGameCharacter player) {
        StringBuilder facts = new StringBuilder();
        if (player != null && player.getVehicle() == vehicle) {
            fact(facts, "inside", vehicle.getDriver() == player ? "the player is driving it" : "the player is in it");
        }
        if (her.getVehicle() == vehicle) fact(facts, "you", "you are sitting in it");
        return facts.toString();
    }

    private static String joinFacts(String a, String b) {
        return a.isEmpty() ? b : b.isEmpty() ? a : a + "," + b;
    }

    /** Model as the game names it ("Chevalier Nyala"), and paint colour when it is painted. */
    private static String vehicleFacts(BaseVehicle vehicle) {
        StringBuilder facts = new StringBuilder();
        var script = vehicle.getScript();
        if (script != null) {
            String model = zombie.core.Translator.getTextOrNull("IGUI_VehicleName" + script.getName());
            fact(facts, "model", model != null ? model : script.getName());
        }
        var tank = vehicle.getPartById("GasTank");
        if (tank != null && tank.getContainerCapacity() > 0) {
            int litres = (int) Math.floor(tank.getContainerContentAmount());
            fact(facts, "fuel", litres <= 0 ? "empty" : litres + " of " + tank.getContainerCapacity() + " litres");
        }
        String colour = vehicleColour(vehicle, script);
        if (colour != null) {
            fact(facts, "colour", colour);
            if (PAINT_LOGGED.add(System.identityHashCode(vehicle)) && PAINT_LOGGED.size() < 40) {
                // For tuning the colour words against what the player sees.
                System.out.println(String.format(java.util.Locale.ROOT, "[LLMNPC] paint %s h=%.2f s=%.2f v=%.2f -> %s",
                    script == null ? "?" : script.getName(), vehicle.getColorHue(), vehicle.getColorSaturation(),
                    vehicle.getColorValue(), colour));
            }
        }
        return facts.toString();
    }

    private static final java.util.Set<Integer> PAINT_LOGGED = new java.util.HashSet<>();
    private static final Map<String, String[]> SKIN_COLOURS = new HashMap<>();

    /**
     * The colour the player sees. Many vehicles are drawn from a coloured texture (a taxi's
     * yellow, a step van's livery, a white trailer) and their paint value is not shown: the
     * yellow cab read "white" from its paint (in the game, 2026-11-06). So the texture comes
     * first: a strong colour covering 30% of it wins. Otherwise a painted vehicle has its
     * paint colour, and an unpainted one its texture's main colour ("black and white").
     */
    private static String vehicleColour(BaseVehicle vehicle, zombie.scripting.objects.VehicleScript script) {
        String[] skin = null;
        if (script != null && script.getSkinCount() > 0) {
            var chosen = script.getSkin(Math.max(0, Math.min(vehicle.getSkinIndex(), script.getSkinCount() - 1)));
            if (chosen != null && chosen.texture != null) {
                skin = SKIN_COLOURS.computeIfAbsent(chosen.texture, Surroundings::textureColours);
            }
        }
        if (skin != null && skin[0] != null) return skin[0];
        if (vehicle.isDoColor()) {
            return colourName(vehicle.getColorHue(), vehicle.getColorSaturation(), vehicle.getColorValue());
        }
        return skin != null ? skin[1] : null;
    }

    /** {strong colour or null, main colour or null} of a vehicle texture, read once from its file. */
    private static String[] textureColours(String texture) {
        try {
            String path = zombie.ZomboidFileSystem.instance.getString("media/textures/" + texture + ".png");
            java.io.File file = new java.io.File(path);
            if (!file.exists()) return new String[] {null, null};
            java.awt.image.BufferedImage image = javax.imageio.ImageIO.read(file);
            if (image == null) return new String[] {null, null};
            Map<String, Integer> counts = new HashMap<>();
            int total = 0;
            float[] hsv = new float[3];
            for (int y = 0; y < image.getHeight(); y += 4) {
                for (int x = 0; x < image.getWidth(); x += 4) {
                    int pixel = image.getRGB(x, y);
                    if ((pixel >>> 24) < 128) continue;
                    java.awt.Color.RGBtoHSB((pixel >> 16) & 255, (pixel >> 8) & 255, pixel & 255, hsv);
                    counts.merge(colourName(hsv[0], hsv[1], hsv[2]), 1, Integer::sum);
                    total++;
                }
            }
            if (total == 0) return new String[] {null, null};
            List<Map.Entry<String, Integer>> ranked = new ArrayList<>(counts.entrySet());
            ranked.sort((a, b) -> b.getValue() - a.getValue());
            String strong = null;
            for (Map.Entry<String, Integer> entry : ranked) {
                String name = entry.getKey();
                boolean plain = name.equals("black") || name.equals("white") || name.equals("grey");
                if (!plain && entry.getValue() >= 0.3 * total) { strong = name; break; }
            }
            String main = ranked.get(0).getKey();
            if (ranked.size() > 1 && ranked.get(1).getValue() >= 0.25 * total) {
                main = main + " and " + ranked.get(1).getKey();
            }
            System.out.println("[LLMNPC] skin " + texture + " -> strong=" + strong + " main=" + main);
            return new String[] {strong, main};
        } catch (Exception | LinkageError exc) {
            System.out.println("[LLMNPC] skin " + texture + " unreadable: " + exc);
            return new String[] {null, null};
        }
    }

    /** A plain colour word for a paint's hue, saturation and value (each 0 to 1). */
    static String colourName(float hue, float saturation, float value) {
        if (hue > 1f) hue /= 360f;
        if (value < 0.15f) return "black";
        // In the game a white step van read 0.45-0.8 and a black one 0.2-0.45 (2026-11-05).
        if (saturation < 0.15f) return value > 0.55f ? "white" : value > 0.38f ? "grey" : "black";
        String[] names = {"red", "orange", "yellow", "green", "teal", "blue", "purple", "pink"};
        float[] edges = {0.04f, 0.11f, 0.19f, 0.45f, 0.53f, 0.71f, 0.81f, 0.95f};
        String name = "red";
        for (int i = 0; i < edges.length; i++) {
            if (hue < edges[i]) { name = names[i]; break; }
        }
        if (value < 0.45f && !name.equals("black")) name = "dark " + name;
        return name;
    }

    /** Rooms by kind, floors, and floor area in tiles: what "the biggest house" needs. */
    private final Map<Long, String> burnt = new HashMap<>();
    private final Map<Long, Long> burntAt = new HashMap<>();
    static final long BURN_REFRESH_MS = 60_000;

    /**
     * ",burned=yes" or ",burned=partly" from what she or the player can see of it: the walls, floors,
     * roof and fences on its squares that use the game's burnt tile sets (walls_burnt_01,
     * floors_burnt_01, roofs_burnt_01, fencing_burnt_01). Burned when a third of the surfaces seen
     * are burnt (at least 8 seen); partly when 3 or more, or a tenth, are. Seeing too little keeps
     * the last verdict. Asked "is that house burned?", she could only guess (in the game, 2026-11-05).
     * Read at most once a minute per building.
     */
    private String burnFact(IsoCell cell, BuildingDef def, Sight sight) {
        long now = System.currentTimeMillis();
        Long at = burntAt.get(def.getID());
        if (at != null && now - at < BURN_REFRESH_MS) return burnt.get(def.getID());
        int burned = 0, seen = 0;
        Map<String, Integer> walls = new HashMap<>();
        // Its own squares and one more east and south: those walls stand on the next square.
        for (int z = 0; z <= def.getMaxLevel() + 1; z++) {
            for (int x = def.getX(); x <= def.getX2(); x++) {
                for (int y = def.getY(); y <= def.getY2(); y++) {
                    IsoGridSquare square = cell.getGridSquare(x, y, z);
                    if (square == null) continue;
                    Boolean visible = null;   // asked once per square, and only where there is a surface
                    var objects = square.getObjects();
                    for (int i = 0; i < objects.size(); i++) {
                        var sprite = objects.get(i).getSprite();
                        String name = sprite == null || sprite.getName() == null ? "" : sprite.getName();
                        boolean surface = name.startsWith("walls_") || name.startsWith("floors_")
                            || name.startsWith("roofs_") || name.startsWith("fencing_");
                        if (surface) {
                            if (visible == null) visible = sight.clear(x, y, z);
                            if (visible) {
                                seen++;
                                if (name.contains("burnt")) burned++;
                            }
                        }
                        if (z == 0 && name.startsWith("walls_") && !name.startsWith("walls_interior")) {
                            String colour = Props.colourOf(name);
                            if (colour != null) walls.merge(colour, 1, Integer::sum);
                        }
                    }
                }
            }
        }
        String before = burnt.getOrDefault(def.getID(), "");
        String verdict = before.contains("burned=yes") ? ",burned=yes" : before.contains("burned=partly") ? ",burned=partly" : "";
        if (seen >= 8) {
            verdict = burned * 3 >= seen ? ",burned=yes" : burned >= 3 || burned * 10 >= seen && burned > 0 ? ",burned=partly" : "";
            // How much of what is seen: a house with burnt doorways and one black wall is "partly",
            // and so is one still standing on a third of its walls.
            if (!verdict.isEmpty()) verdict += ",burnt_share=" + Math.round(100f * burned / seen);
        } else if (burned >= 3) {
            verdict = ",burned=partly";
        } else if (!verdict.isEmpty() && before.contains("burnt_share=")) {
            verdict += ",burnt_share=" + before.replaceAll(".*burnt_share=(\\d+).*", "$1");
        }
        String fact = verdict;
        // The colour of its outside walls, the most common one ("what colour is that building?").
        String wall = walls.entrySet().stream().max(Map.Entry.comparingByValue()).map(Map.Entry::getKey).orElse(null);
        if (wall != null) fact += ",walls=" + wall;
        burnt.put(def.getID(), fact);
        burntAt.put(def.getID(), now);
        return fact;
    }

    private static String buildingFacts(BuildingDef def) {
        StringBuilder facts = new StringBuilder();
        java.util.LinkedHashSet<String> kinds = new java.util.LinkedHashSet<>();
        int area = 0;
        for (RoomDef room : def.getRooms()) {
            area += room.area;
            String name = room.getName() == null ? "" : label(room.getName());
            if (!name.isEmpty() && !name.equals("empty") && kinds.size() < 8) {
                kinds.add(name);
            }
        }
        fact(facts, "rooms", def.getRooms().size() + (kinds.isEmpty() ? "" : " (" + String.join("/", kinds) + ")"));
        fact(facts, "floors", String.valueOf(Math.max(1, def.getMaxLevel() - def.getMinLevel() + 1)));
        fact(facts, "area", String.valueOf(area));
        fact(facts, "width", String.valueOf(def.getW()));
        fact(facts, "depth", String.valueOf(def.getH()));
        return facts.toString();
    }

    private static void fact(StringBuilder facts, String name, String value) {
        if (value == null || value.isBlank()) return;
        String clean = value.replaceAll("[|;,=]", " ").trim();
        if (facts.length() > 0) facts.append(',');
        facts.append(name).append('=').append(clean);
    }

    static String vehicleLabel(String script) {
        String name = script == null ? "" : script.toLowerCase();
        if (name.contains("police")) return "police car";
        if (name.contains("ambulance")) return "ambulance";
        if (name.contains("fire")) return "fire truck";
        if (name.contains("pickup")) return "pickup truck";
        if (name.contains("van")) return "van";
        if (name.contains("truck")) return "truck";
        if (name.contains("trailer")) return "trailer";
        if (name.contains("car") || name.contains("sport") || name.contains("taxi")) return "car";
        return "vehicle";
    }

    /** "metal_shelves" -> "metal shelves"; "smallbox" stays one word. */
    static String label(String type) {
        return type.replace('_', ' ').replace('|', ' ').replace(';', ' ').trim().toLowerCase();
    }

    private zombie.characters.IsoPlayer viewer;

    /**
     * Seen by her or by the player (2026-11-06): she knows what is in either's line of
     * sight, as if they looked around together. Benches behind a store corner were on his
     * screen and out of her line, and she said she saw none. For talk and moving only: her
     * fighting uses her own sight, in NpcBody.
     */
    private boolean sees(IsoCell cell, IsoGridSquare from, IsoGridSquare to, boolean ignoreDoors) {
        // What he points at counts as seen: a cabinet behind the bathroom wall was scanned but not
        // learned, and his "this one" fell to the sink (2026-11-14).
        if (to != null && System.currentTimeMillis() < attendUntil && to.getX() == attendX && to.getY() == attendY
                && to.getZ() == attendZ) return true;
        if (clear(cell, from, to, ignoreDoors)) return true;
        if (viewer == null) return false;
        int index = viewer.getPlayerNum();
        if (to.isCouldSee(index) || to.isCanSee(index)) return true;
        // His screen is not his line of sight: the game draws every outdoor thing around him and
        // only darkens what is out of line. The benches behind the store corner were out of both
        // lines, and never "seen" by the game's flag either, yet plainly on screen. So: outdoors
        // and near him. Indoors stays line of sight: the game cuts rooms away from the screen.
        return to.getRoom() == null
            && Math.hypot(to.getX() - viewer.getX(), to.getY() - viewer.getY()) <= SCREEN_TILES;
    }

    static final float SCREEN_TILES = 20f;
    static final float SHARE_TILES = 12f;

    private static boolean clear(IsoCell cell, IsoGridSquare from, IsoGridSquare to, boolean ignoreDoors) {
        return LosUtil.lineClear(cell, from.getX(), from.getY(), from.getZ(), to.getX(), to.getY(), to.getZ(),
            ignoreDoors) != LosUtil.TestResults.Blocked;
    }

    private static void append(StringBuilder out, List<Found> found, int limit) {
        found.sort((a, b) -> Float.compare(a.distance, b.distance));
        java.util.Set<String> done = new java.util.HashSet<>();
        int added = 0;
        for (int i = 0; i < found.size() && added < limit; i++) {
            if (!done.add(found.get(i).text)) continue;   // the pointed-at square scanned twice
            out.append(found.get(i).text);
            added++;
        }
    }

    private static String entry(String kind, String key, String label, float x, float y, float z, boolean sight,
                                String state) {
        return entry(kind, key, label, x, y, z, sight, state, "");
    }

    static String entryFor(String kind, String key, String label, float x, float y, float z, boolean sight,
                           String state, String facts) {
        return entry(kind, key, label, x, y, z, sight, state, facts);
    }

    private static String entry(String kind, String key, String label, float x, float y, float z, boolean sight,
                                String state, String facts) {
        return kind + "|" + key + "|" + label + "|" + String.format(java.util.Locale.ROOT, "%.1f", x) + "|" + String.format(java.util.Locale.ROOT, "%.1f", y)
            + "|" + (int) z + "|" + (sight ? 1 : 0) + "|" + state + "|" + facts + ";";
    }
}
