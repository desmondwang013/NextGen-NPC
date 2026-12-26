package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Guards on her spoken lines that hold whatever model the player picks (2026-12-08: "we don't make assumptions
 * on what models the players are gonna use"). The prompt shapes her voice; these only catch what any model can slip
 * into: tile counts and bearings said out loud, his name on every line, the same long line again in another game,
 * and the known AI-isms (counted in the decision log, never rewritten).
 */
public final class Voice {
    private Voice() {}

    static final String NUM = "(?:\\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|thirteen|fourteen"
        + "|fifteen|sixteen|seventeen|eighteen|nineteen|twenty|thirty|forty|fifty|a few|a couple of|a couple)";
    static final String DIR = "(?:north|south|east|west)(?:-?(?:east|west))?|northeast|northwest|southeast|southwest";
    // "eight tiles west of us", "3 tiles to the north", "12 tiles away": a game's measure, not a person's
    static final Pattern TILES_DIR = Pattern.compile("(?i)\\b" + NUM + "\\s+tiles?\\s+(?:to\\s+the\\s+)?(?:" + DIR
        + ")(?:\\s+of\\s+(?:you|us|me|here|it|them))?\\b");
    static final Pattern TILES = Pattern.compile("(?i)\\b" + NUM + "\\s+tiles?(?:\\s+(?:away|off|from\\s+(?:you|us|me|here)))?\\b");
    static final Pattern TIDY = Pattern.compile("\\s+([,.!?])");
    static final Pattern THERE_TWICE = Pattern.compile("(?i)\\b((?:right |over |out )?there),?\\s+(?:over there|not far)\\b");

    // --- her own story, said too often (2026-12-16: "my dad" in every other answer) ---
    // Measured on that night's prompts: cutting her past lines changed nothing, and a bare count ("dad came up in 4 of
    // your last 20 lines") made it worse, because it names the topic and says nothing else. What worked is the count
    // with what follows from it, for one reply. It is worked out fresh for each decision from her last lines and is
    // never kept: when the topic has dropped out of them, the note is gone. Left out when he names the topic, answers
    // her line about it, or asks for a story.
    static final int HABIT_LINES = 20, LONG_LINE_CHARS = 110, LONG_LINES_OF = 5, LONG_LINES_NEED = 2;
    static final java.util.Set<String> NOT_TOPICS = java.util.Set.of("the", "and", "own", "old", "new", "best", "little", "big",
        "first", "last", "lucky", "favorite", "favourite", "whole", "only", "other", "name", "number", "life", "way", "time",
        "day", "voice", "past", "self", "head", "hand", "hands", "eyes", "face", "feet", "back", "side", "that", "this", "out",
        "for", "with", "she", "her", "his", "him", "you", "was", "had", "has", "more", "than", "then", "there", "here", "when");
    static final Pattern MINE = Pattern.compile("\\b(?:my|her)\\s+([a-z']+)(?:\\s+([a-z']+))?");
    static final Pattern REFERS_BACK = Pattern.compile("(?i)\\b(he|he's|he'll|him|his|she|she's|her|hers|they|them|their|that|that's)\\b");
    static final Pattern ASKS_STORY = Pattern.compile("(?i)\\b(story|tell me|what happened|how did you|talk about)\\b");

    /**
     * The things of her own story: what follows "my" or "her" in her card's background and her own life facts, when
     * it comes up there more than once ("her dad", "my softball number"; not "had her trapped").
     */
    public static java.util.Set<String> storyWords(String... sources) {
        String text = String.join(" ", sources).toLowerCase(java.util.Locale.ROOT);
        java.util.Set<String> out = new java.util.LinkedHashSet<>();
        Matcher m = MINE.matcher(text);
        while (m.find()) {
            String w = m.group(1);
            if (NOT_TOPICS.contains(w) && m.group(2) != null) w = m.group(2);
            w = w.replace("'s", "").replace("'", "");
            if (w.length() < 3 || NOT_TOPICS.contains(w)) continue;
            Matcher again = Pattern.compile("\\b" + Pattern.quote(w) + "(?:'s|s)?\\b").matcher(text);
            int seen = 0;
            while (again.find()) seen++;
            if (seen >= 2) out.add(w);
        }
        return out;
    }

    static boolean has(String line, String word) {
        return Pattern.compile("(?i)\\b" + Pattern.quote(word) + "(?:'s|s)?\\b").matcher(line).find();
    }

    /**
     * A note on her own talk for this one reply, or "". own: her last spoken lines, oldest first; his: the line she
     * is answering ("" when no one spoke).
     */
    public static String habitNote(List<String> own, String his, java.util.Set<String> storyWords) {
        if (own == null || own.isEmpty()) return "";
        his = his == null ? "" : his;
        if (ASKS_STORY.matcher(his).find()) return "";
        List<String> lines = own.subList(Math.max(0, own.size() - HABIT_LINES), own.size());
        // Live in the talk: he names it, or his line speaks of someone or something in her last line ("He'll be fine").
        String live = his + " " + (REFERS_BACK.matcher(his).find() ? lines.get(lines.size() - 1) : "");
        String topic = null;
        int most = 0;
        for (String w : storyWords) {
            if (has(live, w)) continue;
            int n = 0;
            for (String line : lines) if (has(line, w)) n++;
            if (n > most) {
                most = n;
                topic = w;
            }
        }
        List<String> notes = new ArrayList<>();
        if (topic != null) {
            notes.add("your " + topic + " has come up in " + most + " of your last " + lines.size() + " lines; he has heard it,"
                + " and people don't keep coming back to one thing: unless he asks about it, this reply leaves your " + topic + " out");
        }
        List<String> recent = lines.subList(Math.max(0, lines.size() - LONG_LINES_OF), lines.size());
        int longs = 0;
        for (String line : recent) if (line.length() > LONG_LINE_CHARS) longs++;
        if (longs >= LONG_LINES_NEED) notes.add(longs + " of your last " + recent.size() + " lines ran long: keep this one to a sentence");
        return String.join("; ", notes);
    }

    /** Tile counts said out loud become what a person would say. */
    public static String plain(String text) {
        if (text == null || text.isEmpty()) return text;
        String out = TILES_DIR.matcher(text).replaceAll("over there");
        out = TILES.matcher(out).replaceAll("not far");
        out = THERE_TWICE.matcher(out).replaceAll("$1");   // "right there, over there"
        return TIDY.matcher(out).replaceAll("$1");
    }

    /**
     * His name again so soon: dropped where it is only a call ("Andrew! I'm bit!", "Hold still, Andrew."). Kept when it
     * is more than that ("Janis. Alright.") or when none of her last few lines had it.
     */
    public static String lessName(String text, String first, Collection<String> recent) {
        if (text == null || text.isEmpty() || first == null || first.isBlank()) return text;
        Pattern name = Pattern.compile("\\b" + Pattern.quote(first) + "\\b", Pattern.CASE_INSENSITIVE);
        if (!name.matcher(text).find()) return text;
        boolean lately = false;
        List<String> lines = new ArrayList<>(recent);   // oldest first
        for (int i = Math.max(0, lines.size() - 3); i < lines.size(); i++) {
            if (name.matcher(lines.get(i)).find()) lately = true;
        }
        if (!lately) return text;
        String q = Pattern.quote(first);
        String out = text;
        out = Pattern.compile("(?i)^\\s*(?:hey,?\\s+)?" + q + "\\s*[,!]\\s*").matcher(out).replaceFirst("");
        out = Pattern.compile("(?i),\\s*" + q + "\\s*([.!?])").matcher(out).replaceAll("$1");
        out = Pattern.compile("(?i),\\s*" + q + "\\s*,").matcher(out).replaceAll(",");
        out = out.trim();
        if (out.isEmpty()) return text;
        return Character.toUpperCase(out.charAt(0)) + out.substring(1);
    }

    // Closers and stock phrases models fall into (the voice bench, 2026-12-01). Counted, not rewritten.
    static final List<Pattern> TICS = List.of(
        Pattern.compile("(?i)\\bthat'?s a start\\b"), Pattern.compile("(?i)\\bthat'?s something\\b"),
        Pattern.compile("(?i)\\bgood thing i'?m here\\b"), Pattern.compile("(?i)\\bstill breathing\\b"),
        Pattern.compile("(?i)\\bmagnet for trouble\\b"), Pattern.compile("(?i)\\bcareful what you wish for\\b"),
        Pattern.compile("(?i)\\blet'?s keep it that way\\b"), Pattern.compile("(?i)\\b(?:is|'s) a luxury\\b"),
        Pattern.compile("(?i)\\bdon'?t get used to it\\b"), Pattern.compile("(?i)\\bdon'?t make a (?:thing|habit) of it\\b"),
        Pattern.compile("(?i)\\bsounds like a name\\b"), Pattern.compile("(?i)\\bask me again when\\b"),
        // heard in the 40-minute test (2026-12-08)
        Pattern.compile("(?i)\\balmost too quiet\\b"), Pattern.compile("(?i)\\bdone worse with less\\b"),
        Pattern.compile("(?i)\\bpractice makes perfect\\b"), Pattern.compile("(?i)\\ba lifetime ago\\b"),
        Pattern.compile("(?i)\\b(?:in|for) the end times\\b"));

    // Only calling her or checking she is there ("Amy?", "amy!", "hey", "you there?", "Amy, you there?"): a person
    // answers that with a word ("What?", "Yeah?"), not a report (2026-12-12).
    static final Pattern CHECK_IN = Pattern.compile("(?i)^\\s*(?:hey|hello|yo|oi|psst|you there|are you there|you around|"
        + "you ok(?:ay)?|you good|do you copy|you copy|still there|still with me)\\s*[?!.]*\\s*$");

    /** His line only calls her by name or checks she is there. */
    public static boolean isCallOnly(String text, String herName) {
        if (text == null) return false;
        String t = text.replaceAll("\\s*\\((?:over the radio|said into the walkie-talkie[^)]*)\\)\\s*$", "").trim();
        if (herName != null && !herName.isBlank()) {
            String first = herName.trim().split("\\s+")[0];
            t = t.replaceAll("(?i)^(?:hey,?\\s+)?" + Pattern.quote(first) + "\\s*[,?!.]*\\s*", "").trim();
            if (t.isEmpty()) return true;
        }
        return CHECK_IN.matcher(t).matches();
    }

    // "Still here", "still with you", "still waiting", "still getting that gun": she tells him she is still at it
    // when he can see it (2026-12-12: too often).
    static final Pattern STILL = Pattern.compile("(?i)\\bstill (?:here|there|with you|around|right here|behind you|waiting|"
        + "on it|at it|working|going|getting|doing|trying|looking|coming|good|okay|ok|fine|alive|breathing|in one piece)\\b");

    // "I'm here", "I'm right here" to each call (2026-12-13: four calls, four times "I'm right here").
    static final Pattern HERE = Pattern.compile("(?i)\\bi(?:'|\u2019| a)?m (?:right )?here\\b");

    static final Pattern HERE_ALONE = Pattern.compile("(?i)^(?:[a-z]+, )?(?:i(?:'|\u2019| a)?m (?:right )?here|(?:right|still) here|"
        + "i(?:'|\u2019| a)?m still here)(?:, [a-z]+)?[.!]*$");

    /** The answer to a call without its "I'm here." / "Right here." sentence, when something else is left
     *  (2026-12-13: the prompt rule alone left it in half her answers). */
    public static String dropHere(String text) {
        if (text == null || text.isEmpty()) return text;
        String[] parts = text.trim().split("(?<=[.!?])\\s+");
        StringBuilder kept = new StringBuilder();
        for (String part : parts) {
            if (HERE_ALONE.matcher(part.trim()).matches()) continue;
            if (kept.length() > 0) kept.append(' ');
            kept.append(part.trim());
        }
        return kept.length() == 0 ? text : kept.toString();
    }

    /** What of a reply still arriving can be shown: up to its last whole sentence. */
    public static String wholeSentences(String text) {
        Matcher m = Pattern.compile("[.!?](?=\\s|$)").matcher(text);
        int end = -1;
        while (m.find()) end = m.end();
        return end < 0 ? "" : text.substring(0, end);
    }

    public static boolean saysStill(String text) {
        return text != null && (STILL.matcher(text).find() || HERE.matcher(text).find());
    }

    /** The first known AI-ism in the line, or "". */
    public static String tic(String text) {
        if (text == null) return "";
        for (Pattern p : TICS) {
            Matcher m = p.matcher(text);
            if (m.find()) return m.group().toLowerCase();
        }
        Matcher still = STILL.matcher(text);   // 2026-12-12: "still here", "still getting it" on most check-ins
        if (still.find()) return still.group().toLowerCase();
        return "";
    }

    /**
     * Her long lines across every game, kept beside the logs (llmnpc/spoken.txt): the same long line again, word for
     * word or nearly, is not said (2026-11-28 and 30: "Good. Better than being alone in this mess." in two worlds).
     * Short lines ("Yeah, okay.") repeat as anyone's do.
     */
    public static final class History {
        static final int KEEP = 80;
        static final int LONG = 25;
        final File file;
        final List<String> lines = new ArrayList<>();

        public History(File file) {
            this.file = file;
            try {
                if (file != null && file.isFile()) {
                    for (String l : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) if (!l.isBlank()) lines.add(l);
                }
            } catch (Exception ignored) {
                // unreadable: start empty
            }
        }

        public synchronized boolean repeats(String say) {
            if (say == null || say.length() < LONG) return false;
            String s = say.toLowerCase();
            for (String l : lines) if (Search.ratio(s, l.toLowerCase()) >= 0.85) return true;
            return false;
        }

        public synchronized void add(String say) {
            if (say == null || say.length() < LONG) return;
            lines.add(say.replace('\n', ' '));
            while (lines.size() > KEEP) lines.remove(0);
            if (file == null) return;
            try {
                file.getParentFile().mkdirs();
                Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
            } catch (Exception exc) {
                Log.warn("voice", "could not save " + file + ": " + exc);
            }
        }
    }
}
