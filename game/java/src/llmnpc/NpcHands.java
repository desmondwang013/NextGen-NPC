package llmnpc;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.ItemPickerJava;
import zombie.inventory.types.Food;
import zombie.inventory.types.InventoryContainer;
import zombie.iso.IsoCell;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoWorldInventoryObject;

/**
 * Items for her: what is in a container or on the ground, which of them a tag wants, and taking
 * them, the way vanilla's single-player transfer does (remove from the source, add to her bag).
 */
final class NpcHands {
    private NpcHands() {}

    /** Tags the brain may send, and what she takes when it sends none. */
    static final List<String> DEFAULT_TAGS = List.of("food", "drink", "medical", "ammo", "weapon");

    /** Never taken, whatever the tag: fixtures, corpses, wound states. */
    private static final java.util.Set<String> NEVER = java.util.Set.of(
        "Furniture", "Hidden", "Corpse", "ZedDmg", "Wound", "MaleBody", "Ears", "Bug");

    /** What the game files an item under, said plainly: "food", "medical", "weapon". */
    static String kindOf(InventoryItem item) {
        String category = category(item);
        // The game's food type also holds cigarettes (Junk), pills (FirstAid), seeds and bait:
        // only what it files as Food is food (cigarillos were taken as food, 2026-11-06).
        if (item instanceof Food food && (category.equals("Food") || category.isEmpty()
                || category.equals("AnimalPart") && food.getHungerChange() < 0)) {
            return food.isRotten() ? "rotten food" : isDrink(food) ? "drink" : "food";
        }
        if (item.isFluidContainer() && (category.equals("Food") || category.equals("Water") || category.equals("WaterContainer"))) {
            // B42 drinks are ordinary items holding a fluid: a cola, a juice box, a water bottle. Asked
            // for a drink, she passed all three by (2026-11-08). A gas can is filed elsewhere.
            var fluid = item.getFluidContainerFromSelfOrWorldItem();
            return fluid == null || fluid.isEmpty() ? "empty bottle" : fluid.isPoisonous() ? "tainted drink" : "drink";
        }
        return switch (category) {
            case "FirstAid", "Bandage" -> "medical";
            case "Ammo" -> "ammo";
            case "Tool", "ToolWeapon" -> "tool";
            case "Clothing", "Accessory", "ProtectiveGear", "Appearance" -> "clothing";
            case "Bag", "Container" -> "bag";
            case "Literature", "SkillBook", "Cartography" -> "reading";
            case "LightSource", "FireSource" -> "light";
            case "Electronics", "Communications" -> "electronics";
            case "Material", "RecipeResource", "Paint" -> "material";
            case "Junk", "Memento", "Teddy", "Entertainment" -> "junk";
            default -> category.endsWith("Weapon") && !category.equals("BrokenWeapon") ? "weapon"
                : category.isEmpty() ? "other" : category.toLowerCase();
        };
    }

    /** Eases thirst more than hunger, or holds a drink (B42 sodas carry theirs as a fluid). */
    static boolean isDrink(Food food) {
        var fluid = food.getFluidContainerFromSelfOrWorldItem();
        if (fluid != null && !fluid.isEmpty() && !fluid.isPoisonous()) return true;
        return food.getThirstChange() < 0 && Math.abs(food.getThirstChange()) > Math.abs(food.getHungerChange());
    }

    private static String category(InventoryItem item) {
        String category = item.getDisplayCategory();
        return category == null ? "" : category;
    }

    /** A name as she may write it, lower case, without what her lists add after names ("(rotten)", "(stale)", "(his)"). */
    static String bareName(String words) {
        if (words == null) return "";
        return words.toLowerCase().replace("(rotten)", "").replace("(stale)", "").replace("(his)", "").trim()
            .replaceAll("\\s+", " ");
    }

    /** Whether a tag wants this item. A tag that is no kind ("beans", "batteries") is matched by name. */
    static boolean wants(InventoryItem item, String tag) {
        // A thing a character pack keeps out of her hands until he gives it to her (Amy: her father's pendant).
        if (item.hasModData() && item.getModData().rawget(NO_TAKE_KEY) != null) return false;
        if (NEVER.contains(category(item))) {
            return false;
        }
        // What her list adds after a name ("Chicken (Whole) (rotten)", "Hoodie (his)") is not part of it: she copies
        // names as she sees them (2026-12-08: drop(item=Chicken (Whole) (rotten)) found nothing).
        String want = bareName(tag);
        String kind = kindOf(item);
        switch (want) {
            case "look", "nothing", "none" -> {
                return false;   // open it and see what is inside, take nothing
            }
            case "everything", "all", "anything", "any", "loot", "useful" -> {
                return !kind.equals("junk") && !kind.equals("rotten food");
            }
            case "food" -> { return kind.equals("food"); }
            case "rotten", "rotten food", "spoiled", "spoiled food", "gone bad", "gone off", "bad food", "off food" -> {
                return kind.equals("rotten food");
            }
            case "drink", "drinks", "water" -> {
                // Not every item filed under Food is the game's food type (a ComboItem is not): casting
                // one froze her mid-search, every frame (session 3, 2026-11-07).
                return kind.equals("drink") || item instanceof Food food && kind.equals("food") && isDrink(food);
            }
            case "medical", "medicine", "meds", "first aid", "bandages", "bandage" -> { return kind.equals("medical"); }
            case "ammo", "ammunition", "bullets" -> { return kind.equals("ammo"); }
            case "weapon", "weapons" -> { return kind.equals("weapon") || category(item).equals("ToolWeapon"); }
            case "tool", "tools" -> { return kind.equals("tool"); }
            case "clothing", "clothes" -> { return kind.equals("clothing"); }
            case "bag", "bags" -> { return kind.equals("bag"); }
            case "books", "book", "reading" -> { return kind.equals("reading"); }
            case "light", "lights" -> { return kind.equals("light"); }
            case "water container", "water containers", "container", "containers", "fluid container", "vessel" -> {
                // Anything that holds water: a bottle, a bowl, a saucepan, a glass (asked for "a water container",
                // she searched for bottles, pots, kettles and cups and missed a bowl and a saucepan, 2026-11-20).
                var fc = item.getFluidContainerFromSelfOrWorldItem();
                return fc != null && (fc.isEmpty() || fc.contains(zombie.entity.components.fluids.Fluid.Water)
                    || fc.contains(zombie.entity.components.fluids.Fluid.TaintedWater));
            }
            default -> {
                String name = item.getDisplayName() == null ? "" : item.getDisplayName().toLowerCase();
                String stem = want.endsWith("s") && want.length() > 3 ? want.substring(0, want.length() - 1) : want;
                return !stem.isEmpty() && (name.contains(stem) || kind.equals(stem));
            }
        }
    }

    /** Every item in an object's containers (a fridge has a freezer too). */
    static List<InventoryItem> contents(IsoObject object) {
        List<InventoryItem> out = new ArrayList<>();
        for (int c = 0; c < object.getContainerCount(); c++) {
            ItemContainer box = object.getContainerByIndex(c);
            if (box != null) {
                out.addAll(box.getItems());
            }
        }
        return out;
    }

    /** The same for every part of a multi-tile container (a two-tile dumpster). */
    static List<InventoryItem> allContents(IsoObject object) {
        List<IsoObject> parts = object.getSquare() == null ? List.of() : Surroundings.partsOf(object.getSquare().getCell(), object);
        if (parts.isEmpty()) return contents(object);
        List<InventoryItem> out = new ArrayList<>();
        for (IsoObject part : parts) out.addAll(contents(part));
        return out;
    }

    /** Fill and mark every part of a container she opens. */
    static void openAll(IsoObject object, IsoPlayer player) {
        List<IsoObject> parts = object.getSquare() == null ? List.of() : Surroundings.partsOf(object.getSquare().getCell(), object);
        for (IsoObject part : parts.isEmpty() ? List.of(object) : parts) {
            fill(part, player);
            markSearched(part);
        }
    }

    /** Loot is made when a container is first opened; she opening one must make it too. */
    static void fill(IsoObject object, IsoPlayer player) {
        for (int c = 0; c < object.getContainerCount(); c++) {
            ItemContainer box = object.getContainerByIndex(c);
            if (box != null && !box.isExplored()) {
                ItemPickerJava.fillContainer(box, player);
                box.setExplored(true);
            }
        }
    }

    /** "Canned Beans x2/Bandage/Kitchen Knife and 4 more", most first; empty for nothing. */
    static String summary(List<InventoryItem> items, int most) {
        List<String> names = new ArrayList<>();
        for (InventoryItem item : items) {
            names.add(item.getDisplayName());
        }
        return summaryOfNames(names, most);
    }

    static String summaryOfNames(List<String> names, int most) {
        Map<String, Integer> counts = new LinkedHashMap<>();
        for (String raw : names) {
            String name = raw == null ? "" : raw.replaceAll("[|;,=/]", " ").trim();
            if (!name.isEmpty()) {
                counts.merge(name, 1, Integer::sum);
            }
        }
        List<Map.Entry<String, Integer>> sorted = new ArrayList<>(counts.entrySet());
        sorted.sort((a, b) -> b.getValue() - a.getValue());
        StringBuilder out = new StringBuilder();
        for (int i = 0; i < Math.min(most, sorted.size()); i++) {
            if (out.length() > 0) out.append('/');
            out.append(sorted.get(i).getKey());
            if (sorted.get(i).getValue() > 1) out.append(" x").append(sorted.get(i).getValue());
        }
        if (sorted.size() > most) {
            out.append(" and ").append(sorted.size() - most).append(" more");
        }
        return out.toString();
    }

    /** The container a key names: "c3573_10898_0_counter1" is the first counter on that square. */
    static IsoObject findContainer(IsoCell cell, String key) {
        if (key.startsWith("o")) {
            return findObjectContainer(cell, key);
        }
        String[] parts = key.substring(1).split("_", 4);
        if (parts.length < 4) return null;
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("^(.*?)(\\d+)$").matcher(parts[3]);
        if (!m.matches()) return null;
        IsoGridSquare square = square(cell, parts);
        if (square == null) return null;
        String type = m.group(1);
        int wanted = Integer.parseInt(m.group(2)), seen = 0;
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            IsoObject object = objects.get(i);
            ItemContainer first = object.getContainerCount() > 0 ? object.getContainerByIndex(0) : null;
            if (first != null && type.equals(first.getType()) && ++seen == wanted) {
                return object;
            }
        }
        return null;
    }

    /** The container an object key names: "oMapleCounter_3574_10898" is the one with containers on
     * that square, on the floor of whoever looks (object keys carry no floor). */
    static IsoObject findObjectContainer(IsoCell cell, String key) {
        String[] parts = key.split("_");
        if (parts.length < 3) return null;
        IsoPlayer player = IsoPlayer.players[0];   // the user, not whoever is updating
        int z = player == null ? 0 : (int) player.getZ();
        IsoGridSquare square;
        try {
            square = cell.getGridSquare(Integer.parseInt(parts[parts.length - 2]), Integer.parseInt(parts[parts.length - 1]), z);
        } catch (NumberFormatException e) {
            return null;
        }
        if (square == null) return null;
        // The key names the group's corner; a counter run's corner piece may hold nothing, its
        // neighbour does ("loot_container is not allowed on O15", 2026-11-07).
        for (int ring = 0; ring <= 2; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dy = -ring; dy <= ring; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    IsoGridSquare there = cell.getGridSquare(square.getX() + dx, square.getY() + dy, square.getZ());
                    if (there == null) continue;
                    var objects = there.getObjects();
                    for (int i = 0; i < objects.size(); i++) {
                        if (objects.get(i).getContainerCount() > 0) return objects.get(i);
                    }
                }
            }
        }
        return null;
    }

    /** The items on the ground a key names: "iX_Y_Z_Base.Bandage" is every bandage lying on that square. */
    static List<IsoWorldInventoryObject> findGround(IsoCell cell, String key) {
        List<IsoWorldInventoryObject> out = new ArrayList<>();
        String[] parts = key.substring(1).split("_", 4);
        IsoGridSquare square = parts.length == 4 ? square(cell, parts) : null;
        if (square == null) return out;
        for (IsoWorldInventoryObject thing : square.getWorldObjects()) {
            if (thing.getItem() != null && parts[3].equals(thing.getItem().getFullType())) {
                out.add(thing);
            }
        }
        return out;
    }

    private static IsoGridSquare square(IsoCell cell, String[] parts) {
        try {
            return cell.getGridSquare(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /** The first item the tags want, earlier tags first, that she has room for; null when none. */
    /** Her own pickups stop at her carry limit (no heavy load): a search took three full gas cans, 33 of 13 kg, and
     *  the load hurt her as she walked (2026-11-26). Something heavier than her whole limit she still takes when she
     *  carries nothing else of weight, so a log can be fetched. */
    static boolean fitsLoad(IsoGameCharacter her, InventoryItem item) {
        float now = her.getInventory().getCapacityWeight();
        float limit = her.getMaxWeight();
        float add = item.getUnequippedWeight();
        return now + add <= limit || (add > limit && now <= limit * 0.25f);
    }

    static InventoryItem nextWanted(List<InventoryItem> items, List<String> tags, IsoGameCharacter her, boolean[] noRoom) {
        for (String tag : tags) {
            for (InventoryItem item : items) {
                if (wants(item, tag)) {
                    if (her.getInventory().hasRoomFor(her, item) && fitsLoad(her, item)) {
                        return item;
                    }
                    noRoom[0] = true;
                }
            }
        }
        return null;
    }

    /** From a container into her bag, as ISTransferAction does in single player. */
    static void take(InventoryItem item, IsoGameCharacter her) {
        ItemContainer from = item.getContainer();
        if (from != null) {
            from.DoRemoveItem(item);
            from.setDrawDirty(true);
            from.setHasBeenLooted(true);
            if (from.getParent() != null) {
                ItemPickerJava.updateOverlaySprite(from.getParent());
            }
            // From a dead body: off its clothes and belt too, as the game's own transfer does, or
            // the body still shows it.
            if (from.getParent() instanceof zombie.iso.objects.IsoDeadBody body) {
                if (body.getWornItems() != null) body.getWornItems().remove(item);
                if (body.getAttachedItems() != null) body.getAttachedItems().remove(item);
                item.setAttachedSlot(-1);
                item.setAttachedSlotType(null);
                item.setAttachedToModel(null);
                body.invalidateCorpse();
            }
        }
        item.setJobDelta(0f);
        her.getInventory().AddItem(item);
        her.getInventory().setDrawDirty(true);
    }

    /** Off the ground into her bag, as ISGrabItemAction does in single player. */
    static void pickUp(IsoWorldInventoryObject thing, IsoGameCharacter her) {
        InventoryItem item = thing.getItem();
        IsoGridSquare square = thing.getSquare();
        if (square != null) {
            square.transmitRemoveItemFromSquare(thing);
        }
        thing.removeFromWorld();
        thing.removeFromSquare();
        thing.setSquare(null);
        item.setWorldItem(null);
        item.setJobDelta(0f);
        her.getInventory().AddItem(item);
        her.getInventory().setDrawDirty(true);
    }

    /** What she carries, not counting what she wears or holds: "Canned Beans x2/Bandage/Mug (his)".
     * What is inside her bags counts too (2026-11-16: his ratchet in her school bag was missing, and she
     * told him she had no wrench). */
    static String carrying(IsoGameCharacter her, int most) {
        List<String> loose = new ArrayList<>();
        addCarried(her, her.getInventory(), loose, 0);
        return summaryOfNames(loose, most);
    }

    private static void addCarried(IsoGameCharacter her, ItemContainer from, List<String> out, int depth) {
        for (InventoryItem item : from.getItems()) {
            boolean onHer = depth == 0 && (item.isWorn() || her.isEquipped(item) || her.isEquippedClothing(item));
            if (!onHer) {
                out.add(item.getDisplayName() + freshness(item) + (isKeepsake(item) ? " (keepsake)" : ""));
            }
            if (depth < 3 && item instanceof InventoryContainer bag && bag.getInventory() != null) {
                addCarried(her, bag.getInventory(), out, depth + 1);
            }
        }
    }

    /** " (rotten)" or " (stale)" after food that has turned, else "" (2026-12-08: asked to toss the meat, she
     *  kept a rotten chicken and threw out fresh food: nothing in her things said which was which). */
    static String freshness(InventoryItem item) {
        if (!(item instanceof Food food)) return "";
        if (food.isRotten()) return " (rotten)";
        if (!food.isFresh()) return " (stale)";
        return "";
    }

    // Supplies are shared (2026-12-20): what she carries is there for either of them to use, and where a
    // thing sits is only about weight. No thing is marked his or hers; the owner marks of 2026-11-15 on older saves
    // are never read. Only a few keepsakes of her own (her character pack marks them) are hers to refuse.
    static final String NO_TAKE_KEY = "LLMNPC_noTake";
    static final String KEEPSAKE_KEY = "LLMNPC_keepsake";

    /** One of her few personal things: handing it over is hers to refuse. */
    static boolean isKeepsake(InventoryItem item) {
        return item != null && item.hasModData() && item.getModData().rawget(KEEPSAKE_KEY) != null;
    }

    /** What someone has in their hands: "Baseball Bat", "Pistol and Flashlight". */
    static String holding(IsoGameCharacter who) {
        InventoryItem first = who.getPrimaryHandItem(), second = who.getSecondaryHandItem();
        String text = first == null ? "" : first.getDisplayName();
        if (second != null && second != first) {
            text += (text.isEmpty() ? "" : " and ") + second.getDisplayName();
        }
        return text.replaceAll("[|;,=/]", " ");
    }

    /** What someone wears that shows: no underwear or socks. "Hoodie/Jeans/Sneakers/School Bag". */
    static String wearing(IsoGameCharacter who, int most) {
        List<String> names = new ArrayList<>();
        var worn = who.getWornItems();
        for (int i = 0; worn != null && i < worn.size(); i++) {
            var item = worn.get(i);
            String where = item.getLocation() == null ? "" : item.getLocation().toString().toLowerCase();
            if (where.contains("underwear") || where.contains("socks") || where.contains("tanktop")
                    || where.contains("bandage") || where.contains("wound")) {
                continue;
            }
            names.add(item.getItem().getDisplayName());
        }
        return summaryOfNames(names, most);
    }

    /** Marks an object searched by her; the bridge marks it true when the player opens it. */
    static void markSearched(IsoObject object) {
        object.getModData().rawset("llmnpcSearched", "npc");
    }
}
