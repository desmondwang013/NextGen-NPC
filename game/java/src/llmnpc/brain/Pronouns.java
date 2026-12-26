package llmnpc.brain;

import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Her prompts call the player "he" (2026-11-29: his character was a woman, Lora, and Amy said "Sounds like a
 * girl's name"). With a female player every he, him, his and himself in what goes to her brain becomes she, her, her
 * and herself, as it leaves. She herself is always "you" there, so no word about her changes. The player's own
 * words stay as typed: on any line, the part after "<name>: " or "player said: " is left alone. So do the lines
 * where "he" is someone else (others): her own words, her card, the news, her memories.
 */
public final class Pronouns {
    private Pronouns() {}

    static final Pattern WORD = Pattern.compile("\\b(he|him|his|himself|He|Him|His|Himself|HE|HIM|HIS)\\b");
    static final Map<String, String> SHE = Map.ofEntries(
        Map.entry("he", "she"), Map.entry("him", "her"), Map.entry("his", "her"), Map.entry("himself", "herself"),
        Map.entry("He", "She"), Map.entry("Him", "Her"), Map.entry("His", "Her"), Map.entry("Himself", "Herself"),
        Map.entry("HE", "SHE"), Map.entry("HIM", "HER"), Map.entry("HIS", "HER"));

    /** The text for her brain: unchanged for a male player. speaker is the player's name in chat lines (may be null). */
    public static String of(String text, boolean female, String speaker) {
        if (!female || text == null || text.isEmpty()) return text;
        StringBuilder out = new StringBuilder(text.length() + 16);
        int start = 0;
        boolean ownBlock = false;   // inside her own life facts or her long-term memory
        while (start <= text.length()) {
            int end = text.indexOf('\n', start);
            if (end < 0) end = text.length();
            String line = text.substring(start, end);
            if (line.startsWith("What you have said about your own life before") || line.startsWith("Long-term memory (")) ownBlock = true;
            else if (ownBlock && !line.startsWith("- ") && !line.startsWith("  - ")) ownBlock = false;
            if (others(line) || (ownBlock && (line.startsWith("- ") || line.startsWith("  - ")))) {
                out.append(line);
            } else {
                int keep = cut(line, speaker);
                out.append(swap(line.substring(0, keep))).append(line, keep, line.length());
            }
            if (end == text.length()) break;
            out.append('\n');
            start = end + 1;
        }
        return out.toString();
    }

    static final String[] OTHERS = { "Who you are:", "How you look:", "How you talk:", "What you know of home:",
        "[what you have heard on the radio", "Last time you and the player talked" };

    /**
     * A line where "he" is someone else: her own words (her dad, a man on the radio), her card, the news, what she
     * remembers. Swapped with the rest, her own line "He went out to check the road blocks" came back to her as "She
     * went out" whenever the player was a woman (found 2026-12-16). These stay as written.
     */
    static boolean others(String line) {
        String l = line.stripLeading();
        // Her spoken lines ("You: ..." in the talk); not the line about herself ("You: health 100/100, ...").
        if (l.startsWith("You: ") && !l.startsWith("You: health")) return true;
        for (String start : OTHERS) if (l.startsWith(start)) return true;
        return false;
    }

    /** Where the player's own words begin on this line, or its length when they do not. */
    static int cut(String line, String speaker) {
        int at = line.length();
        if (speaker != null && !speaker.isEmpty()) {
            int i = line.indexOf(speaker + ": ");
            // His words in the talk; not the line about him ("P1 <name>: right next to you, busy ...").
            if (i >= 0 && !line.startsWith("P1 ")) at = Math.min(at, i + speaker.length() + 2);
        }
        int i = line.indexOf("player said: ");
        if (i >= 0) at = Math.min(at, i + "player said: ".length());
        return at;
    }

    static String swap(String part) {
        Matcher m = WORD.matcher(part);
        StringBuilder out = new StringBuilder(part.length() + 8);
        while (m.find()) m.appendReplacement(out, SHE.get(m.group(1)));
        m.appendTail(out);
        return out.toString();
    }
}
