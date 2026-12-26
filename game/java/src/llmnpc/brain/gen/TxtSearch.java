package llmnpc.brain.gen;

import java.util.*;

/** First generated from an early Python version; this Java is the source now. */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class TxtSearch {
    private TxtSearch() {}

    static List<Object> L(Object... v) { return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(v))); }
    static Set<Object> S(Object... v) { return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(v))); }
    static Map<Object, Object> M(Object... kv) {
        Map<Object, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return Collections.unmodifiableMap(m);
    }

    public static final Set STOP = STOP();
    private static Set STOP() { return S("a", "about", "am", "an", "and", "any", "anything", "are", "around", "as", "at", "be", "been", "but", "by", "can", "could", "did", "do", "does", "for", "from", "go", "he", "her", "here", "him", "his", "how", "i", "if", "in", "into", "is", "it", "its", "just", "know", "like", "look", "looking", "may", "me", "might", "mine", "must", "my", "near", "no", "not", "now", "of", "ok", "okay", "on", "one", "ones", "or", "our", "ours", "over", "please", "recall", "remember", "right", "saw", "see", "seen", "shall", "she", "should", "so", "some", "something", "tell", "that", "the", "their", "them", "then", "there", "these", "they", "thing", "things", "think", "this", "those", "to", "under", "us", "was", "we", "were", "what", "when", "where", "which", "who", "whom", "why", "will", "with", "would", "yes", "you", "your", "yours"); }

    public static final List SAME = SAME();
    private static List SAME() { return L("bin trash garbage rubbish dumpster wastebin", "fridge refrigerator freezer icebox", "car vehicle auto automobile sedan ride", "truck pickup lorry", "church chapel", "police cop cops sheriff policestation", "shop store grocery market supermarket", "house home", "building place", "body corpse dead", "cabinet cupboard overhead", "shelf shelves shelving bookshelf bookshelves bookcase", "get got took take taken grab grabbed picked found", "box crate", "big large huge bigger larger biggest largest", "small little tiny smaller smallest", "far further farther furthest farthest furtherest", "near nearer nearest close closer closest", "door doorway gate", "floor floors storey storeys stories upstairs downstairs level levels", "zombie zombies zed zeds walker walkers"); }

    public static final Map KIND_WORDS = KIND_WORDS();
    private static Map KIND_WORDS() { return M("V", "car cars vehicle vehicles truck trucks pickup van vans auto sedan suv trailer ambulance jeep", "B", "house houses home building buildings shop store church station garage school hospital bar restaurant office warehouse motel gas grocery storage diner upstairs downstairs storey stories basement attic", "C", "bin trash fridge freezer cabinet counter crate box drawer dresser shelf shelves wardrobe locker container oven stove microwave postbox mailbox dumpster", "D", "door doors gate doorway window windows", "O", "object objects prop props furniture stuff", "K", "body bodies corpse corpses dead"); }

    public static final Set PAST = PAST();
    private static Set PAST() { return S("ago", "before", "checked", "earlier", "ever", "passed", "saw", "seen", "visited", "yesterday"); }

    public static final Map COMPARE = COMPARE();
    private static Map COMPARE() { return M("furthest", "far", "farthest", "far", "furtherest", "far", "further", "far", "nearest", "near", "closest", "near", "biggest", "big", "largest", "big", "smallest", "small", "tallest", "tall", "which", "which", "most", "which"); }

    public static final Map USES = USES();
    private static Map USES() { return M("sleep", L("sleep, a bed, rest, lie down, crash for the night, a nap, shut-eye", "bed, mattress, couch, sofa, futon, cot, bunk, sleeping bag", ""), "sit", L("sit down, take a seat, rest your legs", "chair, armchair, stool, bench, couch, sofa, seat, recliner, picnic table", ""), "cook", L("cook, heat up food, fry, bake, boil, warm a meal", "stove, oven, microwave, barbecue, bbq, grill, fireplace, campfire, range, fryer", "needs power unless it burns fuel"), "keep cold", L("keep food cold, chill drinks", "fridge, refrigerator, freezer, cooler, icebox", "cold only with power"), "food", L("find food, something to eat, snacks, groceries", "fridge, freezer, counter, shelves, pantry, cupboard, grocery, vending machine, store dispenser, magazine stand", "may be empty"), "drink", L("something to drink, thirsty, coffee, soda", "vending machine, coffee, popsicle freezer, fridge, water fountain", ""), "wash", L("wash up, clean yourself, take a bath or shower, wash your hands", "bath, bathtub, shower, sink, basin", "water may be off"), "toilet", L("use the toilet, the bathroom, take a leak", "toilet, urinal, outhouse", ""), "laundry", L("do laundry, wash or dry clothes", "washing machine, clothing dryer, dryer, clothesline", "needs power, except a clothesline"), "medical", L("medicine, meds, first aid, bandages, pills", "medicine, pharmacy, clinic, hospital, first aid", "may be empty"), "clothes", L("clothes, something to wear", "dresser, wardrobe, closet, clothing", "may be empty"), "repair", L("fix things, repair, tools, build something", "workbench, tool cabinet, toolbox, mechanic, garage", ""), "fuel", L("fuel, gas, petrol, fill up the tank", "fuel pump, gas station, fossoil", "may be dry or need power"), "transport", L("a car, a ride, wheels, drive somewhere", "", "keys unknown"), "news", L("watch TV, television, listen to the radio, hear the news", "television, tv, radio", "needs power or batteries"), "money", L("cash, money, a till", "cash register, cashregister, safe", ""), "trash", L("throw away trash, toss junk", "bin, dumpster, garbage, trash, recycle", ""), "water source", L("fresh water, fill a bottle, a river or lake", "water, river, lake, pond, well, rain collector", "may need boiling"), "way in or out", L("a way in or out, an exit, an entrance, get inside", "", "may be locked"), "shop", L("a shop, a store, buy or find supplies", "grocery, store, shop, market, gigamart, pharmacy, gas station", ""), "hunt", L("hunt, catch an animal, meat", "deer, rabbit, chicken, pig, cow, sheep, turkey, fawn", ""), "children", L("kids, children, toys", "kids, play castle, toy, crib", ""), "pets", L("a dog, a cat, pets", "dog house, kennel", "")); }

    public static final Map KIND_USES = KIND_USES();
    private static Map KIND_USES() { return M("V", S("transport"), "D", S("way in or out")); }

    public static final Map NOT = NOT();
    private static Map NOT() { return M("sleep", L("flower bed", "bed rock")); }

    public static final Set PLANTS = PLANTS();
    private static Set PLANTS() { return S("bush", "flower bed", "plant", "tree stump", "tree"); }

    public static final Set USE_STOP = USE_STOP();
    private static Set USE_STOP() { return S("a", "an", "and", "any", "anything", "are", "around", "be", "can", "could", "do", "does", "down", "find", "for", "get", "here", "inside", "is", "keep", "need", "of", "or", "our", "out", "place", "put", "really", "some", "something", "somewhere", "take", "that", "the", "there", "this", "to", "up", "use", "way", "what", "where", "with", "would", "you", "your"); }

    public static final List DIGEST_USES = DIGEST_USES();
    private static List DIGEST_USES() { return L("sleep", "food", "keep cold", "cook", "drink", "wash", "toilet", "medical", "water source", "transport", "fuel", "shop", "repair", "hunt"); }

    public static final Map KIND_NAMES = KIND_NAMES();
    private static Map KIND_NAMES() { return M("B", L("building", "buildings"), "V", L("vehicle", "vehicles"), "C", L("container", "containers"), "D", L("door", "doors"), "K", L("dead body", "dead bodies"), "O", L("object", "objects"), "I", L("item on the ground", "items on the ground")); }

    public static final Map MEANING_MODELS = MEANING_MODELS();
    private static Map MEANING_MODELS() { return M("minishlab/potion-base-8M", M("query_prefix", "", "calibration", L(Double.valueOf(0.15776917338371277), Double.valueOf(0.05), Double.valueOf(0.2053770273923874), Double.valueOf(0.05))), "minishlab/potion-base-32M", M("query_prefix", "", "calibration", L(Double.valueOf(0.12951979041099548), Double.valueOf(0.05), Double.valueOf(0.17893826961517334), Double.valueOf(0.05))), "minishlab/potion-retrieval-32M", M("query_prefix", "", "calibration", L(Double.valueOf(0.0889415517449379), Double.valueOf(0.05), Double.valueOf(0.11773619055747986), Double.valueOf(0.05))), "sentence-transformers/all-MiniLM-L6-v2", M("query_prefix", "", "calibration", L(Double.valueOf(0.1748027354478836), Double.valueOf(0.05), Double.valueOf(0.2505554258823395), Double.valueOf(0.05))), "BAAI/bge-small-en-v1.5", M("query_prefix", "Represent this sentence for searching relevant passages: ", "calibration", L(Double.valueOf(0.5208027362823486), Double.valueOf(0.05), Double.valueOf(0.5577118396759033), Double.valueOf(0.05))), "snowflake/snowflake-arctic-embed-xs", M("query_prefix", "Represent this sentence for searching relevant passages: ", "calibration", L(Double.valueOf(0.5155705809593201), Double.valueOf(0.05), Double.valueOf(0.5496602058410645), Double.valueOf(0.05)))); }

}
