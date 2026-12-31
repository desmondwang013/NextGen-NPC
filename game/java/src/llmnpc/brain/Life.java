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
 * remembers what she makes up, so every Amy stays consistent"). Kept per character with each world, in the save
 * (llmnpc/life-<name>.txt, one "title | text" a line), on top of what her card pins ("life"): only the card's
 * facts are the same in every game. Until 2026-12-31 one file was shared by every save (llmnpc/life/<name>.txt),
 * and it carried a world's people and events into a new game ("A fresh save means a fresh her").
 * Shown to her every turn.
 */
public final class Life {
    static final int KEEP = 40;
    File file;                                                  // this world's own; null until a world is loaded
    final File shared;                                          // the file every save shared before 2026-12-31
    final List<String> pinned;                                  // from her card: the same for every player
    final Map<String, String> said = new LinkedHashMap<>();     // title (lower case) -> "title | text"

    public Life(File shared, List<String> pinned) {
        this.shared = shared;
        this.pinned = pinned == null ? List.of() : pinned;
    }

    /**
     * Takes this world's own file from its save folder. A world she lived in before worlds had their own gets
     * the shared file's lines once, so nothing she said there is lost; a new world starts with her card only.
     * The shared file itself is left as it is.
     */
    public synchronized void useWorld(File dir, boolean livedHere) {
        said.clear();
        file = null;
        if (dir == null || shared == null) return;
        File own = new File(dir, "life-" + shared.getName());
        try {
            if (!own.isFile()) {
                dir.mkdirs();
                if (livedHere && shared.isFile()) Files.copy(shared.toPath(), own.toPath());
                else Files.write(own.toPath(), new ArrayList<String>(), StandardCharsets.UTF_8);
                Log.info("life", (livedHere && shared.isFile() ? "taken from the shared file: " : "a new world, starting empty: ") + own);
            }
            for (String l : Files.readAllLines(own.toPath(), StandardCharsets.UTF_8)) {
                int bar = l.indexOf(" | ");
                if (bar > 0) said.put(l.substring(0, bar).trim().toLowerCase(), l.trim());
            }
        } catch (Exception exc) {
            Log.warn("life", "could not read " + own + ": " + exc);
        }
        file = own;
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
