package llmnpc.brain;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import llmnpc.brain.gen.TxtSearch;

/**
 * Finding library entries from loose words (brain/search.py) and what things are for
 * (brain/uses.py). Three signals added up: words (typo-tolerant), meaning (MiniLM), structure.
 */
public final class Search {
    private Search() {}

    static final Set<String> STOP = Contract.strings(TxtSearch.STOP);
    static final Map<String, Integer> CONCEPT = new HashMap<>();
    static final Map<String, String> KIND_OF = new HashMap<>();
    static final List<String> DIRECTIONS = List.of("north", "northeast", "east", "southeast", "south", "southwest", "west", "northwest");
    static final Set<String> PAST = Contract.strings(TxtSearch.PAST);
    @SuppressWarnings("unchecked")
    static final Map<String, String> COMPARE = (Map<String, String>) (Map<?, ?>) TxtSearch.COMPARE;

    static {
        int index = 0;
        for (Object group : TxtSearch.SAME) {
            for (String w : Py.split((String) group)) CONCEPT.put(w, index);
            index++;
        }
        for (Map.Entry<?, ?> e : ((Map<?, ?>) TxtSearch.KIND_WORDS).entrySet()) {
            for (String w : Py.split((String) e.getValue())) KIND_OF.put(w, (String) e.getKey());
        }
    }

    public static final double KEEP_AT = 0.55, USE_FLOOR = 0.5, USE_WEIGHT = 1.0;
    public static final int MAX_RESULTS = 6, MAX_COMPARED = 8;

    private static final Pattern NS_EW = Pattern.compile("\\b(north|south)\\s+(east|west)\\b");
    private static final Pattern ALNUM = Pattern.compile("[a-z0-9]+");

    public static List<String> words(String text) {
        text = text.toLowerCase().replace("-", " ");
        text = NS_EW.matcher(text).replaceAll("$1$2");
        List<String> out = new ArrayList<>();
        Matcher m = ALNUM.matcher(text);
        while (m.find()) out.add(m.group());
        return out;
    }

    public static String stem(String word) {
        for (String end : new String[]{"ies", "es", "s"}) {
            if (word.length() > 4 && word.endsWith(end) && !CONCEPT.containsKey(word)) {
                return word.substring(0, word.length() - end.length()) + (end.equals("ies") ? "y" : "");
            }
        }
        return word;
    }

    public static double similar(String a, String b) {
        if (a.equals(b) || stem(a).equals(stem(b))) return 1.0;
        if (CONCEPT.containsKey(a) && CONCEPT.get(a).equals(CONCEPT.get(b))) return 0.9;
        if (a.length() >= 4 && b.length() >= 4) {
            double ratio = ratio(a, b);
            if (ratio >= 0.8) return ratio;
        }
        return 0.0;
    }

    /** difflib.SequenceMatcher(None, a, b).ratio(), the same algorithm (no junk; words are short). */
    public static double ratio(String a, String b) {
        int la = a.length(), lb = b.length();
        if (la + lb == 0) return 1.0;
        Map<Character, List<Integer>> b2j = new HashMap<>();
        for (int j = 0; j < lb; j++) b2j.computeIfAbsent(b.charAt(j), k -> new ArrayList<>()).add(j);
        if (lb >= 200) {   // autojunk: popular elements dropped, as CPython does
            int ntest = lb / 100 + 1;
            b2j.entrySet().removeIf(e -> e.getValue().size() > ntest);
        }
        int matched = 0;
        List<int[]> queue = new ArrayList<>();
        queue.add(new int[]{0, la, 0, lb});
        while (!queue.isEmpty()) {
            int[] q = queue.remove(queue.size() - 1);
            int[] x = longest(a, b, b2j, q[0], q[1], q[2], q[3]);
            int i = x[0], j = x[1], k = x[2];
            if (k > 0) {
                matched += k;
                if (q[0] < i && q[2] < j) queue.add(new int[]{q[0], i, q[2], j});
                if (i + k < q[1] && j + k < q[3]) queue.add(new int[]{i + k, q[1], j + k, q[3]});
            }
        }
        return 2.0 * matched / (la + lb);
    }

    private static int[] longest(String a, String b, Map<Character, List<Integer>> b2j, int alo, int ahi, int blo, int bhi) {
        int besti = alo, bestj = blo, bestsize = 0;
        Map<Integer, Integer> j2len = new HashMap<>();
        for (int i = alo; i < ahi; i++) {
            Map<Integer, Integer> newj2len = new HashMap<>();
            List<Integer> js = b2j.get(a.charAt(i));
            if (js != null) {
                for (int j : js) {
                    if (j < blo) continue;
                    if (j >= bhi) break;
                    int k = j2len.getOrDefault(j - 1, 0) + 1;
                    newj2len.put(j, k);
                    if (k > bestsize) {
                        besti = i - k + 1;
                        bestj = j - k + 1;
                        bestsize = k;
                    }
                }
            }
            j2len = newj2len;
        }
        while (besti > alo && bestj > blo && a.charAt(besti - 1) == b.charAt(bestj - 1)) {
            besti--;
            bestj--;
            bestsize++;
        }
        while (besti + bestsize < ahi && bestj + bestsize < bhi
                && a.charAt(besti + bestsize) == b.charAt(bestj + bestsize)) {
            bestsize++;
        }
        return new int[]{besti, bestj, bestsize};
    }

    public static final class Query {
        public String text;
        public List<String> terms;
        public Set<String> kinds = new LinkedHashSet<>();
        public String direction = "";
        public String compare = "";
        public boolean past = false;
        public int total = 0;
        public Map<String, Double> uses = new LinkedHashMap<>();
        public List<Scored> matched = new ArrayList<>();
    }

    public static Query parse(String text) {
        List<String> found = words(text);
        Query q = new Query();
        q.text = text;
        q.terms = new ArrayList<>();
        for (String w : found) if (w.length() > 1 && !STOP.contains(w) && !DIRECTIONS.contains(w) && !COMPARE.containsKey(w)) q.terms.add(w);
        for (String w : found) if (PAST.contains(w)) q.past = true;
        for (String w : found) {
            if (DIRECTIONS.contains(w) && q.direction.isEmpty()) q.direction = w;
            if (COMPARE.containsKey(w) && (q.compare.isEmpty() || q.compare.equals("which") || q.compare.equals("most"))) {
                q.compare = COMPARE.get(w);
            }
            String kind = KIND_OF.containsKey(w) ? KIND_OF.get(w) : KIND_OF.get(stem(w));
            if (kind != null) q.kinds.add(kind);
        }
        return q;
    }

    public static double bearingScore(String wanted, double dx, double dy) {
        if (Math.abs(dx) < 1 && Math.abs(dy) < 1) return 0.0;
        double angle = Ranking.pymod(Math.toDegrees(Math.atan2(dx, -dy)), 360);
        int actual = (int) Math.floor((angle + 22.5) / 45) % 8;
        int w = DIRECTIONS.indexOf(wanted);
        int gap = Math.min(Math.floorMod(actual - w, 8), Math.floorMod(w - actual, 8));
        return gap == 0 ? 1.0 : gap == 1 ? 0.5 : -0.5;
    }

    /** The meaning model as search uses it: similarity on its own scale, calibrated to 0..1. */
    public interface Embedder {
        /** Cosine similarity of the question a against the passage b, or null when not loaded. */
        Double similarity(String a, String b);

        /** The same, but never waits to embed the passage b: null when it is not ready yet. */
        default Double similarityIfReady(String a, String b) {
            return similarity(a, b);
        }

        double[] calibration();   // floor, span, use floor, use span

        default Double meaningIfReady(String a, String b) {
            Double s = similarityIfReady(a, b);
            if (s == null) return null;
            double[] c = calibration();
            return Math.max(0.0, Math.min(1.0, (s - c[0]) / c[1]));
        }

        default Double meaning(String a, String b) {
            Double s = similarity(a, b);
            if (s == null) return null;
            double[] c = calibration();
            return Math.max(0.0, Math.min(1.0, (s - c[0]) / c[1]));
        }

        default Double useMeaning(String a, String b) {
            Double s = similarity(a, b);
            if (s == null) return null;
            double[] c = calibration();
            return Math.max(0.0, Math.min(1.0, (s - c[2]) / c[3]));
        }
    }

    /** A library entry as search reads it (Library.Entry). */
    public interface Item {
        String kind();

        String text();

        Double x();

        Double y();

        boolean inView();

        Map<String, Object> facts();

        List<String> uses();
    }

    public record Scored(Item entry, double score, String why) {}

    public static Scored score(Query query, Item entry, Embedder embedder, List<double[]> here) {
        List<String> entryWords = words(entry.text());
        double wordScore = 0;
        if (!query.terms.isEmpty()) {
            double sum = 0;
            for (String term : query.terms) {
                double best = 0;
                for (String w : entryWords) best = Math.max(best, similar(term, w));
                sum += best;
            }
            wordScore = sum / Math.sqrt(query.terms.size());
        }
        Double meaning = embedder != null ? embedder.meaningIfReady(query.text, entry.text()) : null;
        double meaningScore = meaning == null ? 0.0 : meaning;
        double total = wordScore + 0.8 * meaningScore;
        List<String> why = new ArrayList<>();
        why.add("words " + Py.f(wordScore, 2));
        why.add("meaning " + Py.f(meaningScore, 2));
        if (!query.kinds.isEmpty() && query.kinds.contains(entry.kind())) {
            total += 0.5;
            why.add("kind");
        }
        TreeSet<String> common = new TreeSet<>(entry.uses());
        common.retainAll(query.uses.keySet());
        if (!common.isEmpty()) {
            double best = 0;
            for (String u : common) best = Math.max(best, query.uses.get(u));
            total += USE_WEIGHT * best;
            why.add("use " + String.join("/", common));
        }
        if (entry.x() != null && !here.isEmpty()) total -= 0.002 * Math.hypot(entry.x() - here.get(0)[0], entry.y() - here.get(0)[1]);
        if (!query.direction.isEmpty() && entry.x() != null) {
            double aim = -Double.MAX_VALUE;
            for (double[] h : here) aim = Math.max(aim, bearingScore(query.direction, entry.x() - h[0], entry.y() - h[1]));
            total += 0.5 * aim;
            why.add("direction " + (aim >= 0 ? "+" : "") + Py.f(aim, 1));
        }
        return new Scored(entry, total, String.join(", ", why));
    }

    /** {List<Scored>, Query}. */
    public static Object[] search(String text, List<? extends Item> entries, Embedder embedder, List<double[]> here, int limit) {
        Query query = parse(text);
        for (Map.Entry<String, Double> e : Uses.wantedUses(text, embedder).entrySet()) {
            if (e.getValue() >= USE_FLOOR) query.uses.put(e.getKey(), e.getValue());
        }
        if (!query.compare.isEmpty() && !query.kinds.isEmpty()) {
            List<Item> same = new ArrayList<>();
            for (Item e : entries) if (query.kinds.contains(e.kind())) same.add(e);
            List<Item> visible = new ArrayList<>();
            for (Item e : same) if (e.inView()) visible.add(e);
            if (visible.size() >= 2 && !query.past) same = visible;
            if (!query.direction.isEmpty()) {
                List<Item> kept = new ArrayList<>();
                for (Item e : same) {
                    if (e.x() == null) {
                        kept.add(e);
                        continue;
                    }
                    double best = -Double.MAX_VALUE;
                    for (double[] h : here) best = Math.max(best, bearingScore(query.direction, e.x() - h[0], e.y() - h[1]));
                    if (best > 0) kept.add(e);
                }
                same = kept;
            }
            double x0 = here.get(0)[0], y0 = here.get(0)[1];
            Comparator<Item> order = switch (query.compare) {
                case "far" -> Comparator.comparingDouble(e -> -gap(e, x0, y0));
                case "near" -> Comparator.comparingDouble(e -> gap(e, x0, y0));
                case "big" -> Comparator.comparingDouble(e -> -area(e));
                case "small" -> Comparator.comparingDouble(Search::area);
                default -> null;
            };
            if (order != null && same.size() > MAX_COMPARED) {
                same = new ArrayList<>(same);
                same.sort(order);
            }
            query.total = same.size();
            List<Scored> out = new ArrayList<>();
            for (Item e : same.subList(0, Math.min(MAX_COMPARED, same.size()))) out.add(new Scored(e, 1.0, "compared"));
            return new Object[]{out, query};
        }
        if (query.terms.isEmpty() && query.kinds.isEmpty() && query.direction.isEmpty() && query.uses.isEmpty()) {
            return new Object[]{new ArrayList<Scored>(), query};
        }
        List<Scored> scored = new ArrayList<>();
        for (Item e : entries) scored.add(score(query, e, embedder, here));
        scored.sort((p, q) -> Double.compare(-p.score(), -q.score()));
        for (Scored s : scored) if (s.score() >= KEEP_AT) query.matched.add(s);
        query.total = query.matched.size();
        return new Object[]{new ArrayList<>(query.matched.subList(0, Math.min(limit, query.matched.size()))), query};
    }

    static double gap(Item e, double x0, double y0) {
        return e.x() != null ? Math.hypot(e.x() - x0, e.y() - y0) : 0.0;
    }

    static double area(Item e) {
        Object a = e.facts() == null ? null : e.facts().get("area");
        if (!Py.truthy(a)) return 0.0;
        try {
            return Double.parseDouble(Py.strip(Conditions.pyStr(a)));
        } catch (NumberFormatException exc) {
            return 0.0;
        }
    }

    // ------------------------------------------------------------------ uses

    /** What things are for (brain/uses.py): a bed is for sleeping, a stove for cooking. */
    public static final class Uses {
        private Uses() {}

        @SuppressWarnings("unchecked")
        static final Map<String, List<Object>> USES = (Map<String, List<Object>>) (Map<?, ?>) TxtSearch.USES;
        static final Map<String, List<String>> NAMES = new LinkedHashMap<>();
        static final Set<String> PLANTS = Contract.strings(TxtSearch.PLANTS);
        static final Set<String> USE_STOP = Contract.strings(TxtSearch.USE_STOP);
        static final Map<String, Set<String>> DESCRIPTION_WORDS = new LinkedHashMap<>();
        static final Set<String> SHARED = new LinkedHashSet<>();
        private static final Pattern LETTERS = Pattern.compile("[a-z]+");

        static {
            for (Map.Entry<String, List<Object>> e : USES.entrySet()) {
                List<String> names = new ArrayList<>();
                for (String n : Py.split((String) e.getValue().get(1), ",")) if (!Py.strip(n).isEmpty()) names.add(Py.strip(n));
                NAMES.put(e.getKey(), names);
                DESCRIPTION_WORDS.put(e.getKey(), content((String) e.getValue().get(0)));
            }
            for (Set<String> ws : DESCRIPTION_WORDS.values()) {
                for (String w : ws) {
                    int n = 0;
                    for (Set<String> other : DESCRIPTION_WORDS.values()) if (other.contains(w)) n++;
                    if (n > 1) SHARED.add(w);
                }
            }
        }

        static Set<String> content(String text) {
            Set<String> words = new LinkedHashSet<>();
            Matcher m = LETTERS.matcher(text.toLowerCase());
            while (m.find()) if (!USE_STOP.contains(m.group()) && m.group().length() > 2) words.add(m.group());
            Set<String> out = new LinkedHashSet<>(words);
            for (String w : words) if (w.length() > 4 && w.endsWith("s")) out.add(w.substring(0, w.length() - 1));
            return out;
        }

        static boolean has(String text, String name) {
            return Pattern.compile("\\b" + Pattern.quote(name) + "s?\\b").matcher(text).find();
        }

        public static List<String> usesOf(String kind, String label, Map<String, Object> facts) {
            if (facts == null) facts = Map.of();
            if (PLANTS.contains(label.toLowerCase())) return new ArrayList<>();
            TreeSet<String> found = new TreeSet<>();
            Object kindUses = ((Map<?, ?>) TxtSearch.KIND_USES).get(kind);
            if (kindUses != null) for (Object u : (java.util.Collection<?>) kindUses) found.add((String) u);
            String text = (label + " " + Narrator.fact(facts, "rooms") + " " + Narrator.fact(facts, "kind")).toLowerCase().replace("/", " ");
            for (Map.Entry<String, List<String>> e : NAMES.entrySet()) {
                boolean any = false;
                for (String name : e.getValue()) if (has(text, name)) { any = true; break; }
                boolean not = false;
                Object nots = ((Map<?, ?>) TxtSearch.NOT).get(e.getKey());
                if (nots != null) for (Object n : (List<?>) nots) if (text.contains((String) n)) not = true;
                if (any && !not) found.add(e.getKey());
            }
            if (kind.equals("B")) {
                if (text.contains("bedroom")) found.add("sleep");
                if (text.contains("kitchen")) {
                    found.add("cook");
                    found.add("food");
                }
                if (text.contains("bathroom")) {
                    found.add("wash");
                    found.add("toilet");
                }
            }
            return new ArrayList<>(found);
        }

        public static String usesLine(List<String> uses) {
            if (uses.isEmpty()) return "";
            List<String> parts = new ArrayList<>();
            for (String use : uses) {
                String cond = (String) USES.get(use).get(2);
                parts.add(cond.isEmpty() ? use : use + " (" + cond + ")");
            }
            return "for: " + String.join(", ", parts);
        }

        public static Map<String, Double> wantedUses(String question, Embedder embedder) {
            Set<String> asked = content(question);
            Map<String, Double> scores = new LinkedHashMap<>();
            for (Map.Entry<String, List<Object>> e : USES.entrySet()) {
                Set<String> common = new LinkedHashSet<>(asked);
                common.retainAll(DESCRIPTION_WORDS.get(e.getKey()));
                double score;
                if (common.isEmpty()) {
                    score = 0.0;
                } else {
                    Set<String> own = new LinkedHashSet<>(common);
                    own.removeAll(SHARED);
                    score = !own.isEmpty() ? 0.9 : 0.6;
                }
                if (embedder != null) {
                    Double meaning = embedder.useMeaning(question, (String) e.getValue().get(0));
                    if (meaning != null) score = Math.max(score, meaning);
                }
                if (score > 0) scores.put(e.getKey(), score);
            }
            return scores;
        }

        public static String condition(String use) {
            return USES.containsKey(use) ? (String) USES.get(use).get(2) : "";
        }
    }
}
