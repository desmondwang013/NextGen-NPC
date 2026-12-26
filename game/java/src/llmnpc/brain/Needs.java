package llmnpc.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import llmnpc.brain.gen.TxtWords;

/**
 * How she and the player feel, the place and the utilities, and what she did for herself, in words
 * (brain/needs.py); the weather in words (brain/weather.py); quick lines while busy (brain/quick_lines.py).
 */
public final class Needs {
    private Needs() {}

    @SuppressWarnings("unchecked")
    static final Map<String, String> FEELINGS = (Map<String, String>) (Map<?, ?>) TxtWords.FEELINGS;
    static final java.util.Set<String> SHOWS = Contract.strings(TxtWords.SHOWS);
    @SuppressWarnings("unchecked")
    static final Map<String, String> DEGREE = (Map<String, String>) (Map<?, ?>) TxtWords.DEGREE;
    @SuppressWarnings("unchecked")
    static final Map<String, String> AREAS = (Map<String, String>) (Map<?, ?>) TxtWords.AREAS;
    @SuppressWarnings("unchecked")
    static final Map<String, String> WOKE_WORDS = (Map<String, String>) (Map<?, ?>) TxtWords.WOKE_WORDS;

    static List<Object[]> levels(String text) {
        List<Object[]> out = new ArrayList<>();
        for (String part : Py.split(text == null ? "" : text, ",")) {
            if (part.isEmpty()) continue;
            String[] p = Py.rpartition(part, ":");
            String name = Py.strip(p[0]).toLowerCase();
            String[] q = Py.rpartition(name, ":");
            name = q[2];
            try {
                out.add(new Object[]{name, Integer.parseInt(Py.strip(p[2]))});
            } catch (NumberFormatException e) {
                // skipped, as int() failing in Python
            }
        }
        return out;
    }

    public static String feelingWords(String text) {
        List<String> out = new ArrayList<>();
        for (Object[] l : levels(text)) {
            if (FEELINGS.containsKey((String) l[0])) out.add(DEGREE.getOrDefault(String.valueOf(l[1]), "") + FEELINGS.get((String) l[0]));
        }
        return String.join(", ", out);
    }

    public static String looksWords(String text) {
        List<String> out = new ArrayList<>();
        for (Object[] l : levels(text)) {
            String name = (String) l[0];
            if (FEELINGS.containsKey(name) && SHOWS.contains(name)) out.add(DEGREE.getOrDefault(String.valueOf(l[1]), "") + FEELINGS.get(name));
        }
        return String.join(", ", out);
    }

    public static String areaWords(String zone) {
        String z = zone == null ? "" : zone;
        String plain = Py.strip(z).toLowerCase().replace(" ", "");
        if (AREAS.containsKey(plain)) return AREAS.get(plain);
        if (plain.contains("forest")) return plain.contains("deep") ? "deep in the woods" : "the woods";
        if (plain.contains("farm")) return "farmland";
        return Py.strip(z).toLowerCase();
    }

    static Map<String, String> fields(String text, String sep) {
        Map<String, String> out = new LinkedHashMap<>();
        for (String part : Py.split(text == null ? "" : text, sep)) {
            if (!part.contains("=")) continue;
            String[] p = Py.partition(part, "=");
            out.put(p[0], p[2]);
        }
        return out;
    }

    public static String utilityWords(String text) {
        Map<String, String> f = fields(text, ",");
        if (f.isEmpty()) return "";
        String power = "yes".equals(f.get("generator")) ? "power from a generator" : "power " + f.getOrDefault("power", "off");
        if (f.containsKey("spare")) power += " (the grid is down; a generator stands near here, not running: " + f.get("spare") + ")";
        return power + ", tap water " + f.getOrDefault("water", "off");
    }

    /** NpcCare's report in words: "ate=Canned Beans,bad=1" -> "you ate Canned Beans (it was off)". */
    public static String careWords(String report) {
        Map<String, String> parts = fields(report, ",");
        if (parts.containsKey("smoked")) return "you smoked a " + parts.get("smoked");
        if (parts.containsKey("ate")) return "you ate " + parts.get("ate") + ("1".equals(parts.get("bad")) ? " (it was off)" : "");
        if (parts.containsKey("drank")) {
            return parts.get("drank").equals("tap") ? "you drank water from the tap" : "you drank from " + parts.get("drank");
        }
        if (parts.containsKey("slept")) return "you slept " + parts.get("slept").replace("h", " hours") + " and woke rested";
        if (parts.containsKey("woke")) return WOKE_WORDS.getOrDefault(parts.get("woke"), "you woke up");
        if (parts.containsKey("gave")) return "you handed " + parts.get("gave").replace("/", ", ") + " to the player";
        if (parts.containsKey("took")) {
            String rest = "no_room".equals(parts.get("rest")) ? "; no room for the rest"
                : "too_heavy".equals(parts.get("rest")) ? "; the rest would be too heavy for you" : "";
            return "you took " + parts.get("took").replace("/", ", ") + " from the player into your own things" + rest;
        }
        if (parts.containsKey("washed")) return "you washed the blood and dirt off";
        if (parts.containsKey("rested")) return "you rested in a bed and have your strength back";
        if (parts.containsKey("worn")) {
            return "you put on " + parts.get("worn") + (parts.containsKey("off") ? " (instead of your " + parts.get("off") + ")" : "");
        }
        if (parts.containsKey("equipped")) {
            String broken = parts.containsKey("broken") && !parts.get("broken").isEmpty() ? " (your " + parts.get("broken") + " broke)" : "";
            return "you took " + parts.get("equipped") + " in hand" + broken;
        }
        if ("1".equals(parts.get("sleeping"))) return "you lay down to sleep";
        return "";
    }

    // ------------------------------------------------------------------ weather

    private static Double num(Map<String, String> f, String key) {
        try {
            return f.containsKey(key) ? Double.valueOf(Py.strip(f.get(key))) : null;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String amount(double value, String word) {
        return value < 0.3 ? "light " + word : value >= 0.6 ? "heavy " + word : word;
    }

    private static double orZero(Double d) {
        return d == null || d == 0 ? 0 : d;
    }

    public static String weatherWords(String text) {
        Map<String, String> f = fields(text, ",");
        if (f.isEmpty()) return "";
        double rain = orZero(num(f, "rain")), snow = orZero(num(f, "snow")), fog = orZero(num(f, "fog"));
        Double cloud = num(f, "cloud"), wind = num(f, "wind_kph"), temp = num(f, "temp"), light = num(f, "light");
        List<String> words = new ArrayList<>();
        if ("1".equals(f.get("storm"))) words.add("thunderstorm");
        if (snow > 0.05) words.add(amount(snow, "snow"));
        else if (rain > 0.05) words.add(amount(rain, "rain"));
        if (fog >= 0.7) words.add("thick fog");
        else if (fog >= 0.4) words.add("foggy");
        else if (fog >= 0.15) words.add("misty");
        if (cloud != null && !(rain > 0.05 || snow > 0.05)) {
            words.add(cloud < 0.2 ? "clear sky" : cloud < 0.5 ? "some clouds" : cloud < 0.8 ? "cloudy" : "overcast");
        }
        if (wind != null && wind >= 10) words.add(wind < 25 ? "breezy" : wind < 45 ? "windy" : "very windy");
        if (temp != null) {
            String feel = temp < -5 ? "bitterly cold" : temp < 2 ? "freezing" : temp < 10 ? "cold" : temp < 16 ? "cool"
                : temp < 24 ? "mild" : temp < 30 ? "warm" : "hot";
            words.add(feel + " (about " + Py.round(temp) + "°C)");
        }
        if (light != null && light < 0.2) words.add("dark out");
        else if (light != null && light < 0.45) words.add("getting dark");
        return String.join(", ", words);
    }

    // ------------------------------------------------------------------ quick lines

    /** Lines she can say at once while busy saving herself, before the LLM answers. */
    public static final class QuickLines {
        /** Replays: the first line, so the Java and Python brains say the same. */
        public static volatile boolean firstChoice = false;
        private final Random random;
        private final java.util.ArrayDeque<String> recent = new java.util.ArrayDeque<>();

        public QuickLines(Long seed) {
            random = seed == null ? new Random() : new Random(seed);
        }

        public String pick(String reflex) {
            Object raw = ((Map<?, ?>) TxtWords.QUICK_LINES).get(reflex);
            List<String> options = new ArrayList<>();
            if (raw != null) for (Object line : (List<?>) raw) if (!recent.contains(line)) options.add((String) line);
            if (options.isEmpty()) return null;
            String line = firstChoice ? options.get(0) : options.get(random.nextInt(options.size()));
            recent.addLast(line);
            while (recent.size() > 4) recent.removeFirst();
            return line;
        }
    }
}
