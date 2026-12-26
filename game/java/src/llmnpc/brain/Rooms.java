package llmnpc.brain;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;
import llmnpc.brain.gen.TxtBody;

/** Room names as words (brain/rooms.py): "dinerkitchen" -> "diner kitchen". */
public final class Rooms {
    private Rooms() {}

    static final Set<String> VOCABULARY = Contract.strings(TxtBody.VOCABULARY);
    @SuppressWarnings("unchecked")
    static final Map<String, String> FIXED = (Map<String, String>) (Map<?, ?>) TxtBody.FIXED;
    static final Set<String> ROOM_FIRST = Contract.strings(TxtBody.ROOM_FIRST);
    @SuppressWarnings("unchecked")
    static final Map<String, String> PART_WORDS = (Map<String, String>) (Map<?, ?>) TxtBody.PART_WORDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> WORDS = (Map<String, String>) (Map<?, ?>) TxtBody.WORDS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> BUILDINGS = (Map<String, String>) (Map<?, ?>) TxtBody.BUILDINGS;
    private static final Pattern PARTS = Pattern.compile("[a-z]+(_[a-z]+)+");
    private static final Pattern LETTERS_ONLY = Pattern.compile("[a-z]+");
    private static final Map<String, List<String>> SPLITS = new ConcurrentHashMap<>();
    private static final List<String> NONE = List.of("\u0000none");

    /** The fewest vocabulary words that make up name exactly, or null. */
    static List<String> split(String name) {
        List<String> cached = SPLITS.get(name);
        if (cached != null) return cached == NONE ? null : cached;
        @SuppressWarnings("unchecked")
        List<String>[] best = new List[name.length() + 1];
        best[0] = new ArrayList<>();
        for (int end = 1; end <= name.length(); end++) {
            for (int start = Math.max(0, end - 20); start < end; start++) {
                String word = name.substring(start, end);
                if (best[start] != null && VOCABULARY.contains(word)) {
                    List<String> candidate = new ArrayList<>(best[start]);
                    candidate.add(word);
                    if (best[end] == null || candidate.size() < best[end].size()) best[end] = candidate;
                }
            }
        }
        List<String> out = best[name.length()];
        SPLITS.put(name, out == null ? NONE : out);
        return out;
    }

    public static String roomWords(String name) {
        String plain = Py.strip(name == null ? "" : name).toLowerCase();
        if (plain.isEmpty()) return "";
        if (FIXED.containsKey(plain)) return FIXED.get(plain);
        if (PARTS.matcher(plain).matches()) {
            List<String> parts = new ArrayList<>(Py.split(plain, "_"));
            if (ROOM_FIRST.contains(parts.get(0)) && parts.size() > 1) {
                List<String> moved = new ArrayList<>(parts.subList(1, parts.size()));
                moved.add(parts.get(0));
                parts = moved;
            }
            List<String> out = new ArrayList<>();
            for (String part : parts) {
                String w = PART_WORDS.get(part);
                out.add(w != null && !w.isEmpty() ? w : roomWords(part));
            }
            return String.join(" ", out);
        }
        if (!LETTERS_ONLY.matcher(plain).matches()) return name;
        List<String> words = split(plain);
        if (words == null || words.isEmpty()) return name;
        List<String> out = new ArrayList<>();
        for (String w : words) {
            String said = WORDS.getOrDefault(w, w);
            if (!said.isEmpty()) out.add(said);
        }
        return String.join(" ", out);
    }

    public static String buildingWords(String name) {
        String plain = Py.strip(name == null ? "" : name).toLowerCase();
        if (BUILDINGS.containsKey(plain)) return BUILDINGS.get(plain);
        if (plain.contains("_")) {
            String words = roomWords(plain);
            return words.endsWith(" dining room") ? words.substring(0, words.length() - " dining room".length()) + " restaurant" : words;
        }
        if (plain.endsWith("dining") && !plain.equals("dining")) {
            return roomWords(plain.substring(0, plain.length() - "dining".length())) + " restaurant";
        }
        return roomWords(name);
    }
}
