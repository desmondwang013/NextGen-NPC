package llmnpc.brain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Handles.Known;

/** Reference ranking (interpreter/ranking.py): which thing did the player mean by "that cabinet"? */
public final class Ranking {
    private Ranking() {}

    static final double TYPE_MATCH = 3.0, INSIDE = 4.0, DIRECTION = 2.0, HOVER = 4.0, FACING = 2.0, NEAR = 1.0,
        MENTIONED = 1.0, FACING_DEGREES = 35.0, NEAR_RANGE = 15.0, CLEAR_LEAD = 1.0;
    static final int MAX_CANDIDATES = 3;
    static final Set<String> COMPASS = Set.of("north", "south", "east", "west", "northeast", "northwest", "southeast", "southwest");
    static final Set<String> POINTING_WORDS = Set.of("that", "this", "it", "those", "these", "there");
    static final List<String> SINGLING_CUES = List.of("points at it", "faces it", "inside it", "to the ", "mentioned recently");
    private static final Pattern LETTERS = Pattern.compile("[a-z]+");

    public record Candidate(Known item, double score, List<String> why) {}

    public static final class Reference {
        public final Known likely;
        public final List<Candidate> candidates;

        Reference(Known likely, List<Candidate> candidates) {
            this.likely = likely;
            this.candidates = candidates;
        }

        public List<String> lines(Snapshot snap) {
            List<String> lines = new ArrayList<>();
            if (candidates.isEmpty()) return lines;
            // "each is out there now, not on you": asked for a second sleeping bag seconds after she picked one up,
            // she said "Already got it." with the second one beside her in this list (in game, 2026-12-22).
            lines.add("What the player's words could refer to (facts; each is out there now, not something you carry, "
                + "whatever you picked up before; you decide, and ask only if they really leave it open):");
            for (Candidate c : candidates) {
                // A thing recalled for what it gives comes with its condition and what can be done with it: she
                // has to see at once that it is there, what it lacks and that she can act on it.
                boolean means = false;
                for (String w : c.why) if (w.startsWith("you know of this one")) means = true;
                String thing = c.item.handle + " " + c.item.label;
                if (means) thing += Narrator.count(c.item) + (c.item.state.isEmpty() ? "" : ", " + c.item.state);
                if (means && !c.item.actions.isEmpty()) thing += " [" + String.join(", ", c.item.actions) + "]";
                lines.add("  " + thing + ": " + String.join(", ", c.why));
            }
            boolean singled = false;
            for (Candidate c : candidates) {
                for (String w : c.why) for (String cue : SINGLING_CUES) if (w.contains(cue)) singled = true;
            }
            if (candidates.size() > 1 && !singled) {
                lines.add("  Nothing the player pointed at, faced, named or stands in singles one of these out.");
            }
            return lines;
        }
    }

    /** A word for an end -> words in the names of things that give it. */
    static final Map<String, List<String>> MEANS = Map.of(
        "power", List.of("generator", "gas"),
        "electricity", List.of("generator", "gas"),
        "fuel", List.of("gas", "pump"),
        "light", List.of("flashlight", "lantern", "candle", "generator"),
        // 2026-12-23: "get up on that roof", the ladder six tiles off not in what she was shown: "I don't see a ladder".
        "roof", List.of("ladder", "stairs", "staircase"),
        "upstairs", List.of("stairs", "staircase", "ladder"));

    public static Set<String> wordsOf(String text) {
        Set<String> words = new LinkedHashSet<>();
        Matcher m = LETTERS.matcher(text.toLowerCase());
        while (m.find()) words.add(m.group());
        Set<String> out = new LinkedHashSet<>(words);
        for (String w : words) if (w.endsWith("s") && w.length() > 3) out.add(w.substring(0, w.length() - 1));
        return out;
    }

    static String directionSaid(Set<String> heard) {
        Set<String> found = new LinkedHashSet<>();
        for (String a : List.of("north", "south")) {
            for (String b : List.of("east", "west")) if (heard.contains(a) && heard.contains(b)) found.add(a + b);
        }
        for (String w : heard) if (COMPASS.contains(w)) found.add(w);
        String best = null;
        for (String f : found) if (best == null || f.length() > best.length()) best = f;
        return best;
    }

    static boolean faces(Snapshot snap, Known item) {
        if (snap.playerFacing == null) return false;
        double dx = item.x - snap.playerX, dy = item.y - snap.playerY;
        double gap = Math.toDegrees(Math.atan2(dy, dx) - Math.atan2(snap.playerFacing[1], snap.playerFacing[0]));
        return Math.abs(pymod(gap + 180, 360) - 180) <= FACING_DEGREES;
    }

    /** Python's float %: the result has the sign of the divisor. */
    static double pymod(double a, double b) {
        double r = a % b;
        return (r != 0 && (r < 0) != (b < 0)) ? r + b : r;
    }

    private static Object[] score(Known item, Snapshot snap, Set<String> heard, Set<String> mentioned) {
        double score = 0;
        List<String> why = new ArrayList<>();
        boolean cue = false;
        Set<String> label = wordsOf(item.label);
        Set<String> common = new HashSet<>(heard);
        common.retainAll(label);
        if (!common.isEmpty()) {
            score += TYPE_MATCH;
            cue = true;
            why.add("type matches");
        } else {
            // Asked for an end, not a thing: what she knows of that gives it (2026-12-23: asked to get the power
            // back on, with a generator and a gas can she had seen on the lawn, she knew of no generator).
            for (String word : heard) {
                for (String means : MEANS.getOrDefault(word, List.of())) {
                    if (label.contains(means) && !cue) {
                        score += TYPE_MATCH;
                        cue = true;
                        why.add("you know of this one: a way to what he asks (" + word + ")");
                    }
                }
            }
        }
        String said = directionSaid(heard);
        if (said != null && Narrator.compass(item.x - snap.playerX, item.y - snap.playerY).equals(said)) {
            score += DIRECTION;
            why.add("to the " + said);
        }
        if (item.kind.equals("B") && item.state.contains("the player")
                && (heard.contains("this") || heard.contains("here") || heard.contains("our"))) {
            score += INSIDE;
            cue = true;
            why.add("the player is inside it");
        }
        if (snap.playerHover != null && snap.playerHover.equals(item.key)) {
            score += HOVER;
            cue = true;
            why.add("player points at it");
        }
        double gap = Perception.distance(snap.playerX, snap.playerY, item.x, item.y);
        if (faces(snap, item)) {
            score += FACING;
            why.add("player faces it");
        }
        score += NEAR * Math.max(0.0, 1 - gap / NEAR_RANGE);
        why.add(Py.f0(gap) + " tiles from player");
        if (mentioned.contains(item.handle)) {
            score += MENTIONED;
            why.add("mentioned recently");
        }
        return new Object[]{score, why, cue};
    }

    @SuppressWarnings("unchecked")
    public static Reference rank(String text, List<Known> things, Snapshot snap, Set<String> mentioned) {
        Set<String> heard = wordsOf(text);
        boolean pointing = false;
        for (String w : heard) if (POINTING_WORDS.contains(w)) pointing = true;
        List<Candidate> scored = new ArrayList<>();
        for (Known item : things) {
            Object[] s = score(item, snap, heard, mentioned);
            List<String> why = (List<String>) s[1];
            if ((Boolean) s[2] || (pointing && why.contains("player faces it"))) scored.add(new Candidate(item, (Double) s[0], why));
        }
        scored.sort((a, b) -> Double.compare(-a.score, -b.score));
        if (scored.size() > MAX_CANDIDATES) scored = new ArrayList<>(scored.subList(0, MAX_CANDIDATES));
        if (scored.isEmpty()) return new Reference(null, scored);
        boolean clear = scored.size() == 1 || scored.get(0).score - scored.get(1).score >= CLEAR_LEAD;
        return new Reference(clear ? scored.get(0).item : null, scored);
    }
}
