package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What she has said about her own life (2026-12-09: "She can improvise some details... but make sure she
 * remembers what she makes up, so every Amy stays consistent"). Kept per character in one file that every save on
 * this machine shares (llmnpc/life/<name>.txt, one "title | text" a line), on top of what her card pins ("life").
 * Shown to her every turn, so a dog called Barney stays Barney in every game.
 */
public final class Life {
    static final int KEEP = 40;
    final File file;
    final List<String> pinned;                                  // from her card: the same for every player
    final Map<String, String> said = new LinkedHashMap<>();     // title (lower case) -> "title | text"

    public Life(File file, List<String> pinned) {
        this.file = file;
        this.pinned = pinned == null ? List.of() : pinned;
        try {
            if (file != null && file.isFile()) {
                for (String l : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
                    int bar = l.indexOf(" | ");
                    if (bar > 0) said.put(l.substring(0, bar).trim().toLowerCase(), l.trim());
                }
            }
        } catch (Exception ignored) {
            // unreadable: start empty
        }
    }

    /** Keeps something she made up about herself; a "replaces" title drops the old one. */
    public synchronized void add(String title, String text, String replaces) {
        if (text == null || text.isBlank()) return;
        String t = title == null || title.isBlank() ? text.trim() : title.trim();
        if (t.length() > 40) t = t.substring(0, 40);
        if (replaces != null && !replaces.isBlank()) said.remove(replaces.trim().toLowerCase());
        said.remove(t.toLowerCase());
        said.put(t.toLowerCase(), t.replace('|', '/') + " | " + text.trim().replace('\n', ' ').replace('|', '/'));
        while (said.size() > KEEP) said.remove(said.keySet().iterator().next());
        Log.info("life", "kept: " + t + ": " + text.trim());
        if (file == null) return;
        try {
            file.getParentFile().mkdirs();
            Files.write(file.toPath(), new ArrayList<>(said.values()), StandardCharsets.UTF_8);
        } catch (Exception exc) {
            Log.warn("life", "could not save " + file + ": " + exc);
        }
    }

    /** The prompt block, or "". */
    public synchronized String render() {
        if (pinned.isEmpty() && said.isEmpty()) return "";
        List<String> lines = new ArrayList<>();
        lines.add("What you have said about your own life before (true for you: keep to it, never contradict it; bring it up"
            + " only when it fits):");
        for (String p : pinned) lines.add("- " + p);
        for (String s : said.values()) {
            int bar = s.indexOf(" | ");
            lines.add("- " + (bar > 0 ? s.substring(bar + 3) : s));
        }
        return String.join("\n", lines);
    }
}
