package llmnpc.brain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Where things are (2026-12-16: asked for the gas station in Rosewood she made up where it was, twice, two
 * different ways). The world is never invented: every place here comes from the game's own map (each building and
 * the kinds of room in it), so what she says about one is right.
 *
 * the author's rule: no "I think" about places. In a town her card says she knows, she knows every place and is right. In
 * any other town (Louisville, say) she plainly does not know, and says so.
 */
public final class Places {
    public record Place(String kind, String brand, double x, double y, String town) {
        String label() {
            return brand.isEmpty() ? kind : kind + " (" + brand + ")";
        }
    }

    /** The places of this session's world, or null (no map read, or no card that knows any town). */
    public static volatile Places active;

    /** A kind of place, the room names the map gives its buildings, and the words a player asks for it with. */
    record Kind(String name, List<String> rooms, List<String> words) {}

    static final List<Kind> KINDS = List.of(
        new Kind("gas station", List.of("fossoil", "gas2go", "gasstore", "gasstorage"),
            List.of("gas station", "gas", "petrol", "fuel", "gasoline", "fill up", "refuel", "pump")),
        new Kind("police station", List.of("policeoffice", "policelocker", "policegunstorage", "policearchive", "policehall",
            "policegarage", "policestorage", "policeswat"),
            List.of("police", "cops", "sheriff", "precinct")),
        new Kind("fire station", List.of("firestorage", "firegarage"),
            List.of("fire station", "fire department", "firehouse", "firefighters")),
        new Kind("grocery store", List.of("grocery", "grocerystorage", "gigamart"),
            List.of("grocery", "groceries", "supermarket", "food store", "giga mart", "gigamart")),
        new Kind("corner store", List.of("conveniencestore", "cornerstore", "zippeestore", "generalstore"),
            List.of("corner store", "convenience store", "zippee", "general store")),
        new Kind("pharmacy", List.of("pharmacy", "pharmacystorage"),
            List.of("pharmacy", "drugstore", "drug store", "medicine", "pills")),
        new Kind("medical clinic", List.of("medclinic", "clinic", "medical", "medicaloffice", "hospitalroom", "hospitalhallway"),
            List.of("clinic", "hospital", "doctor", "medical")),
        new Kind("gun store", List.of("gunstore", "gunstorestorage"),
            List.of("gun store", "gun shop", "guns", "ammo", "ammunition")),
        new Kind("hardware store", List.of("toolstore", "toolstorestorage"),
            List.of("hardware", "tool store", "tools")),
        new Kind("mechanic", List.of("mechanic", "carsupply"),
            List.of("mechanic", "auto shop", "car parts", "repair shop")),
        new Kind("school", List.of("classroom", "elementaryclassroom", "secondaryclassroom", "school", "universityclassroom"),
            List.of("school", "college", "university")),
        new Kind("library", List.of("library"), List.of("library")),
        new Kind("bookstore", List.of("bookstore"), List.of("bookstore", "book store", "books")),
        new Kind("church", List.of("church"), List.of("church", "chapel")),
        new Kind("bank", List.of("bank"), List.of("bank")),
        new Kind("bar", List.of("bar"), List.of("bar", "pub", "tavern")),
        new Kind("diner or restaurant", List.of("diner", "restaurant", "restaurantdining", "spiffoskitchen", "pizzawhirled",
            "burgerkitchen", "jayschicken_kitchen"),
            List.of("diner", "restaurant", "spiffo", "pizza", "burger", "somewhere to eat")),
        new Kind("motel", List.of("motelroom", "motelreception"), List.of("motel", "hotel")),
        new Kind("warehouse", List.of("warehouse"), List.of("warehouse")),
        new Kind("storage units", List.of("storageunit"), List.of("storage unit", "self storage", "storage units")),
        new Kind("post office", List.of("post"), List.of("post office", "mail")),
        new Kind("clothing store", List.of("clothesstore", "clothingstore"), List.of("clothing store", "clothes store", "clothes shop")),
        new Kind("electronics store", List.of("electronicsstore", "electronicstore"), List.of("electronics")),
        new Kind("liquor store", List.of("liquorstore"), List.of("liquor", "booze")),
        new Kind("army surplus store", List.of("armysurplus"), List.of("army surplus", "surplus")),
        new Kind("hunting store", List.of("hunting"), List.of("hunting store", "hunting shop")),
        new Kind("garden store", List.of("gardenstore"), List.of("garden store", "garden centre", "garden center", "seeds")),
        new Kind("vet", List.of("vet"), List.of("vet", "veterinary")),
        new Kind("prison", List.of("prisoncells"), List.of("prison", "jail")));

    /** A room name that is also the name over the door. */
    static final Map<String, String> BRANDS = Map.of("fossoil", "Fossoil", "gas2go", "Gas 2 Go", "gigamart", "Giga Mart",
        "zippeestore", "Zippee Market", "spiffoskitchen", "Spiffo's", "pizzawhirled", "Pizza Whirled");

    /** Told with where she is, every time: what a player asks for most. The rest come up when he asks. */
    static final List<String> ALWAYS = List.of("gas station", "police station", "fire station", "grocery store", "pharmacy",
        "medical clinic", "gun store", "hardware store");

    static final double SAME_PLACE_TILES = 40;    // two buildings of one kind this close are one place
    static final double IN_TOWN_RADII = 1.5;       // this many town radii from its middle still counts as that town

    final List<Place> all = new ArrayList<>();
    final Set<String> known = new LinkedHashSet<>();   // the towns she knows, lower case
    final Lore lore;

    Places(Lore lore, Collection<String> knownTowns) {
        this.lore = lore;
        for (String t : knownTowns) known.add(t.toLowerCase(Locale.ROOT).trim());
    }

    /**
     * buildings: {Double x, Double y, List<String> room names}, one per building of the map. Nothing without a
     * towns list (no way to say what she knows).
     */
    public static Places build(List<Object[]> buildings, Lore lore, Collection<String> knownTowns) {
        if (lore == null || lore.towns.isEmpty() || buildings == null) return null;
        Places places = new Places(lore, knownTowns);
        Map<String, Kind> byRoom = new LinkedHashMap<>();
        for (Kind k : KINDS) for (String r : k.rooms) byRoom.put(r, k);
        for (Object[] b : buildings) {
            double x = (Double) b[0], y = (Double) b[1];
            Set<String> kinds = new LinkedHashSet<>();
            Map<String, String> brands = new LinkedHashMap<>();
            for (Object r : (List<?>) b[2]) {
                String room = String.valueOf(r).toLowerCase(Locale.ROOT);
                Kind k = byRoom.get(room);
                if (k == null) continue;
                kinds.add(k.name);
                if (BRANDS.containsKey(room)) brands.put(k.name, BRANDS.get(room));
            }
            for (String kind : kinds) places.add(kind, brands.getOrDefault(kind, ""), x, y);
        }
        Log.info("places", places.all.size() + " places on the map; she knows " + (places.known.isEmpty() ? "no town" : String.join(", ", places.known)));
        return places;
    }

    private void add(String kind, String brand, double x, double y) {
        for (int i = 0; i < all.size(); i++) {
            Place p = all.get(i);
            if (p.kind.equals(kind) && Math.hypot(p.x - x, p.y - y) <= SAME_PLACE_TILES) {
                if (p.brand.isEmpty() && !brand.isEmpty()) all.set(i, new Place(kind, brand, p.x, p.y, p.town));
                return;
            }
        }
        all.add(new Place(kind, brand, x, y, townAt(x, y)));
    }

    /** The town a spot belongs to: the nearest in town radii. "" beyond every town's reach. */
    String townAt(double x, double y) {
        Lore.Town nearest = null;
        double best = Double.MAX_VALUE;
        for (Lore.Town t : lore.towns) {
            double gap = Math.hypot(x - t.x(), y - t.y()) / t.r();
            if (gap < best) {
                best = gap;
                nearest = t;
            }
        }
        return nearest != null && best <= IN_TOWN_RADII ? nearest.name() : "";
    }

    boolean knows(String town) {
        return town != null && !town.isEmpty() && known.contains(town.toLowerCase(Locale.ROOT));
    }

    static String far(double tiles) {
        if (tiles < 950) return "about " + Math.max(10, Math.round(tiles / 10.0) * 10) + " m";
        return "about " + Py.f(tiles / 1000.0, 1) + " km";
    }

    /** The nearest place of a kind in a town she knows; near: only in this town ("" for any she knows). */
    public Place nearest(String kind, double x, double y, String inTown) {
        Place best = null;
        double bestGap = Double.MAX_VALUE;
        for (Place p : all) {
            if (!p.kind.equals(kind) || !knows(p.town)) continue;
            if (inTown != null && !inTown.isEmpty() && !p.town.equalsIgnoreCase(inTown)) continue;
            double gap = Math.hypot(p.x - x, p.y - y);
            if (gap < bestGap) {
                bestGap = gap;
                best = p;
            }
        }
        return best;
    }

    private String where(Place p, double x, double y, String hereTown) {
        String town = p.town.equalsIgnoreCase(hereTown) ? "" : ", in " + p.town;
        return p.label() + " " + far(Math.hypot(p.x - x, p.y - y)) + " to the " + Narrator.compass(p.x - x, p.y - y) + town;
    }

    static final String RULE = " These are exact, from the map in your head: point him there plainly, no \"I think\"."
        + " A place not listed here you cannot place: say you don't know where one is. Never guess where a place is."
        + " When you tell him where one is, you may offer to mark it on his map, and when he says yes:"
        + " {\"module\": \"mark_map\", \"params\": {\"place\": \"<the kind, as listed>\"}}.";

    /** For every prompt: the places she knows round where she stands, or that she does not know this town. */
    public String around(double x, double y) {
        String here = townAt(x, y);
        if (!here.isEmpty() && !knows(here)) {
            return "You do not know " + here + ": you never spent time here, and you cannot say where anything in this town is."
                + " Asked where a place is here, say plainly that you don't know this town. Never guess.";
        }
        List<String> parts = new ArrayList<>();
        for (String kind : ALWAYS) {
            Place p = nearest(kind, x, y, here);
            if (p == null && here.isEmpty()) p = nearest(kind, x, y, "");
            if (p != null) parts.add(where(p, x, y, here));
        }
        if (parts.isEmpty()) return "";
        return "Places you know" + (here.isEmpty() ? "" : " in " + here) + ", from where you stand: " + String.join("; ", parts) + "." + RULE;
    }

    /** The kinds of place his line asks about, by its words. */
    static List<Kind> kindsIn(String line) {
        String text = " " + line.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9' ]", " ").replaceAll("\\s+", " ") + " ";
        List<Kind> found = new ArrayList<>();
        for (Kind k : KINDS) {
            for (String w : k.words) {
                if (text.contains(" " + w + " ") || text.contains(" " + w + "s ")) {
                    found.add(k);
                    break;
                }
            }
        }
        return found;
    }

    static final java.util.regex.Pattern WHERE = java.util.regex.Pattern.compile(
        "\\b(where|nearest|closest|any|find|looking for|look for|is there|are there|know (a|of|any|where)|way to|get to|how far|which way)\\b",
        java.util.regex.Pattern.CASE_INSENSITIVE);

    /**
     * What goes with his line when it asks where a place is: the nearest of each kind he named, in the town he named
     * if he named one, else from where she stands. "" when his line asks for no place.
     */
    public String asked(String line, double x, double y) {
        if (line == null) return "";
        List<Kind> kinds = kindsIn(line);
        if (kinds.isEmpty()) return "";
        String lower = line.toLowerCase(Locale.ROOT);
        String named = "";
        for (Lore.Town t : lore.towns) if (lower.contains(t.name().toLowerCase(Locale.ROOT))) named = t.name();
        // A question about a place: asked outright, or a place and a town named together ("a hospital in Muldraugh?").
        if (!WHERE.matcher(line).find() && named.isEmpty()) return "";
        String here = townAt(x, y);
        String town = named.isEmpty() ? here : named;
        if (!town.isEmpty() && !knows(town)) {
            return "you do not know " + town + ": you cannot say where anything is there, and you say so plainly";
        }
        List<String> parts = new ArrayList<>();
        for (Kind k : kinds) {
            if (parts.size() >= 3) break;
            Place p = nearest(k.name, x, y, town);
            if (p == null && named.isEmpty()) p = nearest(k.name, x, y, "");
            if (p != null) parts.add(where(p, x, y, here));
            else parts.add("no " + k.name + (town.isEmpty() ? " you know of" : " in " + town + " that you know of") + ": say so");
        }
        return "what you know for sure: " + String.join("; ", parts) + ". Exact: say it plainly, and add nothing you were not"
            + " told, such as what stands near it";
    }

    /** The place a "mark_map" step names: by its kind's name or one of its words, nearest in a town she knows. */
    public Place toMark(String what, double x, double y) {
        if (what == null) return null;
        String w = what.toLowerCase(Locale.ROOT).trim();
        Kind kind = null;
        for (Kind k : KINDS) if (k.name.equals(w)) kind = k;
        if (kind == null) {
            List<Kind> found = kindsIn(w);
            if (!found.isEmpty()) kind = found.get(0);
        }
        if (kind == null) return null;
        String here = townAt(x, y);
        if (!here.isEmpty() && !knows(here)) return null;
        Place p = nearest(kind.name, x, y, here);
        return p != null ? p : nearest(kind.name, x, y, "");
    }
}
