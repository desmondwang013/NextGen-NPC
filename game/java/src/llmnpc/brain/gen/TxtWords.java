package llmnpc.brain.gen;

import java.util.*;

/** First generated from an early Python version; this Java is the source now. */
@SuppressWarnings({"unchecked", "rawtypes"})
public final class TxtWords {
    private TxtWords() {}

    static List<Object> L(Object... v) { return Collections.unmodifiableList(new ArrayList<>(Arrays.asList(v))); }
    static Set<Object> S(Object... v) { return Collections.unmodifiableSet(new LinkedHashSet<>(Arrays.asList(v))); }
    static Map<Object, Object> M(Object... kv) {
        Map<Object, Object> m = new LinkedHashMap<>();
        for (int i = 0; i < kv.length; i += 2) m.put(kv[i], kv[i + 1]);
        return Collections.unmodifiableMap(m);
    }

    public static final Map FEELINGS = FEELINGS();
    private static Map FEELINGS() { return M("hungry", "hungry", "thirst", "thirsty", "tired", "tired", "endurance", "out of breath", "panic", "panicked", "pain", "in pain", "sick", "queasy", "stress", "stressed", "unhappy", "unhappy", "bored", "bored", "wet", "wet", "hasacold", "coming down with a cold", "hypothermia", "cold", "hyperthermia", "overheated", "drunk", "drunk", "heavyload", "weighed down by what you carry", "zombie", "feverish"); }

    public static final Set SHOWS = SHOWS();
    private static Set SHOWS() { return S("drunk", "endurance", "hasacold", "heavyload", "hyperthermia", "hypothermia", "pain", "panic", "sick", "tired", "wet"); }

    public static final Map DEGREE = DEGREE();
    private static Map DEGREE() { return M("1", "a little ", "2", "", "3", "very ", "4", "extremely "); }

    public static final Map AREAS = AREAS();
    private static Map AREAS() { return M("forest", "the woods", "deepforest", "deep in the woods", "farm", "a farm", "farmland", "farmland", "townzone", "town", "townzones", "town", "trailerpark", "a trailer park", "vegitation", "open country", "vegetation", "open country", "nav", "by a road", "parkingstall", "a parking lot", "ranch", "a ranch"); }

    public static final Map WOKE_WORDS = WOKE_WORDS();
    private static Map WOKE_WORDS() { return M("bed_gone", "you woke and got up while the player was far away", "zombie", "a zombie came close and woke you", "hurt", "you were hurt in your sleep and woke", "player", "the player spoke and woke you", "player_left", "the player walked off, so you got up", "player_woke", "the player got up, so you did too", "order", "you were told to get up", "noise", "a loud noise close by woke you", "shaken", "the player woke you up"); }

    public static final Map QUICK_LINES = QUICK_LINES();
    private static Map QUICK_LINES() { return M("defending", L("One second, it's on me!", "Hang on, I'm a bit busy here!", "Kind of in the middle of something!", "Let me finish this one first!", "Not now, it's right on me!", "Not now, dammit!"), "fleeing", L("Too many! I'm getting out of here!", "No way, I'm running!", "I'm not dying here. Moving!", "Can't, they're everywhere!", "Later! I need room!"), "retreating", L("There's too many, I'm pulling back!", "Backing up, keep them off me!", "Can't, I'm giving ground here!", "Not with this lot on me!"), "thinking", L("Hmm...", "Uh...", "One sec...", "Hmm, hang on...", "Let me see..."), "recalling", L("Let me think...", "Hmm, let me remember...", "Huh, where was that...", "Hold on, let me think back...", "Hmm, what was it..."), "stuck", L("Whatever that was, no.", "Lost me there. I'm sticking with you.", "Nope. Not following that one.", "Yeah, that's not happening."), "bandaging", L("Hold on, I'm bleeding here.", "Just a second, patching myself up.", "Let me stop the bleeding first.", "Back off a sec, I'm hurt.")); }

    public static final String COMPACT_SYSTEM = COMPACT_SYSTEM();
    private static String COMPACT_SYSTEM() { return "You keep a companion's long-term notes about the player. Given the existing notes and some older lines of talk, return the notes, under 60 words, with only what will still matter in an hour: facts about the player (name, people, places, likes, fears), promises either of them made, and feelings only when something in the lines showed them. Keep names and promises exactly. The companion is \"You\" in the lines, and she knows her own life: never note facts about her (her past, her family, where she is from), and drop any such from the existing notes. Note what the player said about the player, and what passed between the two.\nNever note orders or requests (\"follow me\", \"wait here\", \"keep your distance\"), what anyone is doing now, or things that were asked and could not be done: those are over. No filler such as \"feels neutral\" or \"made no promises\".\nIf nothing lasting is in the lines, return the existing notes unchanged, or the single word none if there are none. Ordinary sentences only: no JSON, no step or condition names, no ids such as Z3 or C2, no coordinates, no preamble."; }

    public static final String LAST_TALK_SYSTEM = LAST_TALK_SYSTEM();
    private static String LAST_TALK_SYSTEM() { return "You describe the latest talk between a companion (\"You\") and the player, for her to recall after a break. Under 45 words, past tense, second person (\"you and the player talked about...\"). Say what it was about, anything agreed or promised, and how it ended or was left. Keep names of people and places exactly (\"the red barn by the river\", not \"a landmark\"), but never quote whole lines or copy their phrasing: describe it. No preamble."; }

    public static final String MERGE_SYSTEM = MERGE_SYSTEM();
    private static String MERGE_SYSTEM() { return "You merge a companion's older memories into one short note, under 50 words. Keep names, places, promises and anything the player asked her to remember, exactly. Drop repeats and anything that no longer matters. Ordinary sentences only, no preamble."; }

}
