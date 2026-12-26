package llmnpc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import zombie.core.properties.PropertyContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoLightSwitch;
import zombie.iso.objects.IsoThumpable;
import zombie.iso.objects.IsoTree;
import zombie.iso.objects.IsoWindow;
import zombie.iso.sprite.IsoSprite;

/**
 * Everything else she can see on the squares around her: benches, chairs, signs, flags, trees,
 * bushes, rocks. Before this the scan kept only five kinds, and "do you see a bench?" was
 * answered blind (in the game, 2026-11-06).
 *
 * Names come from the game: a tile's CustomName and GroupName ("Birchwood Bench", "Stop
 * Sign", "Public Mail Box"), then its container type, then a small table for the few unnamed
 * tile sets (trees, bushes, rocks). Floors, walls, windows, door frames and lights are the
 * building itself, not things in it, and are left out. Identical things close together are one
 * entry with a count ("Birchwood Bench", count 4), so a park is a few lines, not a hundred.
 */
final class Props {
    static final int RANGE = 24;
    static final int MAX_GROUPS = 100;
    static final float GROUP_TILES = 3f;

    /** Unnamed tile sets worth naming, by the start of the tile set's name. */
    private static final String[][] UNNAMED = {
        {"f_bushes", "bush"}, {"boulders", "rock"}, {"vegetation_ornamental", "plant"},
        {"f_flowerbed", "flower bed"}, {"industry_railroad", "railway track"}, {"fittedbarricades", "barricade"},
        // Sets whose name says what every tile in them is (from the game's tile list, 2026-11-06).
        {"signs_miscbrands", "shop sign"}, {"signs_", "sign"}, {"street_roadsigns", "road sign"},
        {"constructedobjects_signs", "sign"}, {"location_shop_mall_signs", "shop sign"},
        {"location_shop_accessories_genericsigns", "shop sign"}, {"advertising_", "advertisement"},
        {"electricity_pylon", "electricity pylon"}, {"radio_tower", "radio tower"}, {"water_tank", "water tank"},
        {"steamboat", "steamboat"}, {"fixtures_escalators", "escalator"}, {"fixtures_fireplaces", "fireplace"},
        {"location_military_tent", "military tent"}, {"desks_", "desk"},
    };
    /** Tile sets that are the building or the ground, never things. */
    private static final String[] STRUCTURE = {
        "floors_", "blends_", "walls_", "roofs_", "fixtures_doors_frames", "fixtures_windows", "fixtures_railings",
        "lighting_", "e_newgrass", "blends_grassoverlays", "d_floorleaves", "d_generic", "d_plants", "overlay_",
        "street_curbs", "fencing_", "carpentry_02", "fixtures_stairs", "location_sewer",
    };
    private static final Map<String, String> TREES = Map.ofEntries(
        Map.entry("americanholly", "American holly"), Map.entry("americanlinden", "American linden"),
        Map.entry("canadianhemlock", "Canadian hemlock"), Map.entry("carolinasilverbell", "Carolina silverbell"),
        Map.entry("cockspurhawthorn", "cockspur hawthorn"), Map.entry("dogwood", "dogwood"),
        Map.entry("easternredbud", "eastern redbud"), Map.entry("redmaple", "red maple"),
        Map.entry("riverbirch", "river birch"), Map.entry("virginiapine", "Virginia pine"),
        Map.entry("yellowwood", "yellowwood"), Map.entry("blackcherry", "black cherry"),
        Map.entry("chestnut", "chestnut"), Map.entry("oak", "oak"), Map.entry("pine", "pine"));

    /**
     * Names for tiles the game leaves unnamed; "" is part of a building. Generated ones first (the
     * game's flags, its item scripts, a vision model: scripts/tiles/label_tiles.py), then the ones
     * labelled by hand, which win.
     */
    private static Map<String, String> labels;

    static synchronized Map<String, String> labels() {
        if (labels == null) {
            labels = new HashMap<>();
            for (String file : new String[] {"/llmnpc/tile_labels_generated.txt", "/llmnpc/tile_labels.txt"}) {
                try (var in = Props.class.getResourceAsStream(file)) {
                    if (in == null) continue;
                    for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                        int eq = line.indexOf('=');
                        if (eq > 0 && !line.startsWith("#")) labels.put(line.substring(0, eq).trim(), line.substring(eq + 1).trim());
                    }
                } catch (java.io.IOException exc) {
                    System.out.println("[LLMNPC] tile labels unreadable: " + file + ": " + exc);
                }
            }
            System.out.println("[LLMNPC] tile labels: " + labels.size());
        }
        return labels;
    }
    /** The game's names that read wrong to a person. */
    private static final Map<String, String> RENAMED = Map.of("Trash", "litter", "LargeStone", "large stone",
        "Large Stone", "large stone");

    /** leaves: for a tree or bush, the leaf tile the game draws on it now ("" bare); null for anything else. */
    record Found(String label, String species, int x, int y, int z, float gap, String tile, boolean part, String leaves,
                 boolean container) {}

    /**
     * A tree or bush tile is bare branches; the game's erosion system draws the season's leaves on it
     * as attached sprites. Every bush read "brown" from its branches (in the game, 2026-11-06).
     */
    static String leavesOf(IsoObject object) {
        var attached = object.getAttachedAnimSprite();
        String leaves = "";
        for (int i = 0; attached != null && i < attached.size(); i++) {
            var instance = attached.get(i);
            IsoSprite sprite = instance == null ? null : instance.getParentSprite();
            if (sprite != null && sprite.getName() != null && colourOf(sprite.getName()) != null) leaves = sprite.getName();
        }
        return leaves;
    }

    /** The tile a big object is named and coloured by: its grid's anchor (a fuel tank spans eight tiles). */
    static IsoSprite anchorOf(IsoSprite sprite) {
        var grid = sprite == null ? null : sprite.getSpriteGrid();
        IsoSprite anchor = grid == null ? null : grid.getAnchorSprite();
        return anchor != null ? anchor : sprite;
    }

    /** Main colour of each tile, measured once from the game's texture packs (scripts/tiles). */
    private static Map<String, String> colours;

    static synchronized String colourOf(String tile) {
        if (colours == null) {
            colours = new HashMap<>();
            try (var in = Props.class.getResourceAsStream("/llmnpc/tile_colours.txt")) {
                if (in != null) {
                    for (String line : new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8).split("\n")) {
                        int eq = line.indexOf('=');
                        if (eq > 0 && !line.startsWith("#")) colours.put(line.substring(0, eq), line.substring(eq + 1).trim());
                    }
                }
                System.out.println("[LLMNPC] tile colours: " + colours.size());
            } catch (java.io.IOException exc) {
                System.out.println("[LLMNPC] tile colours unreadable: " + exc);
            }
        }
        return colours.get(tile);
    }

    private static final java.util.Set<String> UNNAMED_LOGGED = new java.util.HashSet<>();

    private static final class Group {
        final Found first;
        final List<Found> members = new ArrayList<>();
        Group(Found first) { this.first = first; members.add(first); }
    }

    /** Named things on squares within RANGE, nearest groups first, as Surroundings entries. */
    static void scan(IsoCell cell, IsoGridSquare mine, StringBuilder out, Surroundings.Sight sight) {
        int x0 = mine.getX(), y0 = mine.getY(), z0 = mine.getZ();
        List<Found> found = new ArrayList<>();
        for (int x = x0 - RANGE; x <= x0 + RANGE; x++) {
            for (int y = y0 - RANGE; y <= y0 + RANGE; y++) {
                float gap = (float) Math.hypot(x - x0, y - y0);
                if (gap > RANGE) continue;
                IsoGridSquare square = cell.getGridSquare(x, y, z0);
                if (square == null) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {   // B42 lists refuse iterator()
                    IsoObject object = objects.get(i);
                    if (object == square.getFloor()) continue;
                    String[] named = name(object, gap <= Surroundings.CONTAINER_RANGE);
                    if (named != null) {
                        IsoSprite sprite = object.getSprite();
                        IsoSprite anchor = anchorOf(sprite);
                        String tile = anchor == null || anchor.getName() == null ? "" : anchor.getName();
                        boolean plant = object instanceof IsoTree || tile.startsWith("f_bushes");
                        found.add(new Found(named[0], named[1], x, y, z0, gap, tile, anchor != sprite,
                            plant ? leavesOf(object) : null, object.getContainerCount() > 0));
                    }
                }
            }
        }
        // Nearest first, but trees and bushes after everything else: in the woods they filled all
        // MAX_GROUPS and a garden gnome 23 tiles off was never listed (2026-11-14).
        found.sort((a, b) -> Float.compare(a.gap + (a.leaves != null ? 2 * RANGE : 0), b.gap + (b.leaves != null ? 2 * RANGE : 0)));
        List<Group> groups = new ArrayList<>();
        for (Found thing : found) {
            Group home = null;
            for (Group group : groups) {
                if (group.first.label.equals(thing.label) && near(group, thing)) { home = group; break; }
            }
            if (home != null) {
                home.members.add(thing);
            } else if (groups.size() < MAX_GROUPS) {
                groups.add(new Group(thing));
            }
        }
        for (Group group : groups) {
            // The key is the group's corner member, so it stays the same as she walks past.
            Found corner = group.members.get(0);
            float cx = 0, cy = 0;
            for (Found member : group.members) {
                if (member.x < corner.x || (member.x == corner.x && member.y < corner.y)) corner = member;
                cx += member.x + 0.5f;
                cy += member.y + 0.5f;
            }
            cx /= group.members.size();
            cy /= group.members.size();
            // Where she stands to be "by" it: a free square next to its nearest member. Sent to
            // the middle of four picnic tables, she found it blocked (in the game, 2026-11-06).
            // A ladder: its own square, where the climb starts (beside it she only stood there, 2026-11-26).
            boolean isLadder = group.first.label.startsWith("ladder");
            IsoGridSquare free = isLadder ? cell.getGridSquare(group.first.x, group.first.y, group.first.z)
                : freeBeside(cell, group.first, x0, y0);
            if (free != null) {
                cx = free.getX() + 0.5f;
                cy = free.getY() + 0.5f;
            }
            String key = "o" + group.first.label.replaceAll("[^A-Za-z0-9]", "") + "_" + corner.x + "_" + corner.y;
            StringBuilder facts = new StringBuilder();
            // One per object, not per tile: four picnic tables were "12 of them".
            int count = Math.max(1, (int) group.members.stream().filter(m -> !m.part).count());
            boolean run = group.first.label.endsWith("fence") || group.first.label.endsWith("wall");
            if (run && count > 1) facts.append("length=").append(count);    // a fence is long, not many
            else if (count > 1) facts.append("count=").append(count);
            // A colour in the game's own name wins: "White File Cabinet" measured yellow and tan, and a
            // "Brown Armchair" dark red (pressure test across the map, 2026-11-06).
            String named = colourInName(group.first.label);
            String colour = named != null ? named : colourOf(group.first.tile);
            if (group.first.leaves != null) {
                // A tree's trunk is brown whatever the season: what it looks like is its leaves.
                // With nothing attached, its own tile may carry the leaves; brown or black is bare wood.
                String look = group.first.leaves.isEmpty() ? colour : colourOf(group.first.leaves);
                colour = look == null || look.matches("(dark )?(brown|black)") ? "no leaves" : look + " leaves";
            }
            if (colour != null) {
                if (facts.length() > 0) facts.append(',');
                facts.append("colour=").append(colour);
            }
            if (!group.first.species.isEmpty()) {
                if (facts.length() > 0) facts.append(',');
                facts.append("kind=").append(group.first.species);
            }
            Surroundings.placeFacts(facts, cell.getGridSquare(group.first.x, group.first.y, group.first.z));
            if (group.members.stream().anyMatch(m -> m.container)) {
                // Beyond the container scan's 6 tiles a counter is only an object; she may still search
                // it, walking there first ("check the closest counter" did nothing, 2026-11-07).
                if (facts.length() > 0) facts.append(',');
                facts.append("container=yes");
            }
            out.append(Surroundings.entryFor("O", key, group.first.label, cx, cy, corner.z,
                sight.clear(group.first.x, group.first.y, group.first.z), "", facts.toString()));
        }
    }

    /** The free square next to a thing that is nearest to her, or null. */
    private static IsoGridSquare freeBeside(IsoCell cell, Found thing, int x0, int y0) {
        IsoGridSquare best = null;
        double bestGap = Double.MAX_VALUE;
        IsoGridSquare own = cell.getGridSquare(thing.x, thing.y, thing.z);
        var room = own == null ? null : own.getRoom();
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) continue;
                IsoGridSquare square = cell.getGridSquare(thing.x + dx, thing.y + dy, thing.z);
                // Same side of the wall as the thing: the free square by the benches was inside
                // the store, and she could not get through (in the game, 2026-11-06).
                if (square == null || !square.isFree(false) || square.getRoom() != room) continue;
                double gap = Math.hypot(square.getX() - x0, square.getY() - y0);
                if (gap < bestGap) {
                    best = square;
                    bestGap = gap;
                }
            }
        }
        return best;
    }

    private static final String[] COLOUR_WORDS = {"white", "black", "gray", "grey", "red", "blue", "green", "brown",
        "yellow", "orange", "pink", "purple", "beige", "tan", "silver", "gold", "cream"};

    static String colourInName(String label) {
        for (String word : label.toLowerCase(Locale.ROOT).split("[^a-z]+")) {
            for (String colour : COLOUR_WORDS) {
                if (word.equals(colour)) return colour.equals("gray") ? "grey" : colour;
            }
        }
        return null;
    }

    private static boolean near(Group group, Found thing) {
        for (Found member : group.members) {
            if (Math.hypot(member.x - thing.x, member.y - thing.y) <= GROUP_TILES) return true;
        }
        return false;
    }

    /** {label, species} for a thing worth telling her about, or null. */
    static String[] name(IsoObject object, boolean containerInRange) {
        if (object instanceof IsoDoor || object instanceof IsoWindow || object instanceof IsoLightSwitch
                || (object instanceof IsoThumpable t && (t.isDoor() || t.isWindow()))) {
            return null;
        }
        // Gas pumps and generators are listed with their fuel (Surroundings.fuel).
        if (object instanceof zombie.iso.objects.IsoGenerator || Surroundings.isPump(object)) return null;
        // Containers close enough are already listed as C, with their state.
        if (containerInRange && object.getContainerCount() > 0) return null;
        IsoSprite sprite = object.getSprite();
        IsoSprite named = anchorOf(sprite);
        String tile = named == null || named.getName() == null ? "" : named.getName().toLowerCase(Locale.ROOT);
        String set = tile.replaceAll("_\\d+$", "");
        if (object instanceof IsoTree) {
            return new String[] {set.contains("stump") ? "tree stump" : "tree", species(set)};
        }
        // A garden plot (the game's farming): an empty furrow, or what grows there. These tiles have no name of
        // their own, so plots were not in her view: with five empty furrows two tiles off she said "there's no
        // furrows here" and set out to dig new ones (in game, 2026-12-16).
        if (set.startsWith("vegetation_farming")) {
            String plot = plotLabel(object);
            if (plot != null) return new String[] {plot, ""};
        }
        PropertyContainer own = sprite == null ? null : sprite.getProperties();
        boolean customNamed = own != null && own.get("CustomName") != null && !own.get("CustomName").isBlank();
        if (set.startsWith("fencing_") && !customNamed) {
            // Low ones she can hop; tall ones (chain-link) are climbed. Fences were left out as structure,
            // and "is the lot fenced in?" had no answer (missing-sense check, 2026-11-06).
            // The game marks a chain-link fence "tall hoppable": climbed, not stepped over.
            String fence = object.isHoppable() && !object.isTallHoppable() ? "low fence" : "tall fence";
            return new String[] {set.contains("burnt") ? "burnt " + fence : set.contains("damaged") ? "broken " + fence : fence, ""};
        }
        if (set.startsWith("walls_exterior_house_low")) return new String[] {"low wall", ""};
        if (set.startsWith("fixtures_stairs")) return new String[] {"stairs", ""};
        // A ladder (42.22): built ones are carpentry_02 tiles, left out as structure, and "climb the ladder" got
        // "I don't see one" (2026-11-26). Walking to it climbs it (NpcBody.walkTo).
        if (own != null && own.has(zombie.core.properties.IsoPropertyType.LADDER_N, zombie.core.properties.IsoPropertyType.LADDER_S,
                zombie.core.properties.IsoPropertyType.LADDER_E, zombie.core.properties.IsoPropertyType.LADDER_W)) {
            return new String[] {"ladder (up to the floor or roof above)", ""};
        }
        // Outdoor lights are things too: all "lighting_" was left out as structure, so a street lamp he pointed at
        // was "a spot" to her, and she named the fire hydrant near it (2026-12-22). One with no name of its
        // own is a street lamp; a named one (a porch lamp) keeps its name below.
        boolean outdoorLight = set.startsWith("lighting_outdoor");
        if (outdoorLight && !customNamed) return new String[] {"street lamp", ""};
        for (String prefix : STRUCTURE) {
            if (set.startsWith(prefix) && !((set.startsWith("fencing_") || outdoorLight) && customNamed)) return null;
        }
        String byEye = labels().get(tile);
        if (byEye != null) return byEye.isEmpty() ? null : new String[] {byEye, ""};
        PropertyContainer props = sprite == null ? null : sprite.getProperties();
        String custom = props == null ? null : props.get("CustomName");
        if (custom != null && !custom.isBlank()) {
            // The name the game shows the player, from its own list (Moveables.json): the
            // hydrant's tile is "Standpipe", shown as "Fire Hydrant".
            String label;
            try {
                label = zombie.core.Translator.getMoveableDisplayName(object);
            } catch (RuntimeException exc) {
                label = null;
            }
            if (label == null || label.isBlank()) {
                String group = props.get("GroupName");
                label = (group != null && !group.isBlank() ? group + " " : "") + custom;
            }
            label = RENAMED.getOrDefault(label, label);
            String lower = label.toLowerCase(Locale.ROOT);
            if (lower.contains("wall") || lower.contains("tiles") || lower.contains("floor") || lower.contains("carpet")
                    || lower.contains("light switch")) {
                return null;
            }
            return new String[] {clean(label), ""};
        }
        if (object.getContainerCount() > 0 && object.getContainerByIndex(0) != null
                && object.getContainerByIndex(0).getType() != null) {
            String type = object.getContainerByIndex(0).getType().replace('_', ' ');
            return new String[] {clean(type.startsWith("newspaper") ? "newspaper box" : type), ""};
        }
        for (String[] pair : UNNAMED) {
            if (set.startsWith(pair[0])) return new String[] {pair[1], ""};
        }
        // Not named by the game nor by a rule: logged once each, to be labelled by eye later.
        if (!tile.isEmpty() && UNNAMED_LOGGED.size() < 300 && UNNAMED_LOGGED.add(tile)) {
            System.out.println("[LLMNPC] unnamed tile " + tile);
        }
        return null;
    }

    /**
     * What a farming plot is, from what the game keeps on it (SPlantGlobalObject.toModData): "empty furrow", "plot of
     * carrots", "plot of carrots, needs water", "plot of carrots, ready to harvest", "dead garden plot". Null when the
     * object carries no plot data.
     */
    private static String plotLabel(IsoObject object) {
        if (!object.hasModData()) return null;
        var data = object.getModData();
        if (!(data.rawget("state") instanceof String state)) return null;
        if (state.equals("plow")) return "empty furrow";
        if (!state.equals("seeded")) return "dead garden plot";
        String crop = data.rawget("typeOfSeed") instanceof String seed && !seed.isBlank() && !seed.equals("none")
            ? seed.replaceAll("(?<=[a-z])(?=[A-Z])", " ").toLowerCase(Locale.ROOT) : "something";
        String plot = "plot of " + crop;
        if (Boolean.TRUE.equals(data.rawget("hasVegetable"))) return plot + ", ready to harvest";
        // Under 80 the garden job waters it (LLMNPC_Work.lua, Garden.next).
        if (data.rawget("waterLvl") instanceof Number water && water.doubleValue() < 80) return plot + ", needs water";
        return plot;
    }

    private static String species(String set) {
        String plain = set.replaceFirst("^e_", "").replaceAll("(jumbo|xxl|xl|_\\d+)", "").replaceAll("[^a-z]", "");
        // Longest names first: "virginiapine" also contains "pine", and the map has no order.
        String best = "";
        String kind = "";
        for (Map.Entry<String, String> tree : TREES.entrySet()) {
            if (plain.contains(tree.getKey()) && tree.getKey().length() > best.length()) {
                best = tree.getKey();
                kind = tree.getValue();
            }
        }
        return kind;
    }

    private static String clean(String text) {
        return text.replaceAll("[|;,=]", " ").replaceAll("\\s+", " ").trim();
    }

    private Props() {}
}
