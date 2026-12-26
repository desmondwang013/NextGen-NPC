package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.BiFunction;
import java.util.regex.Pattern;
import llmnpc.brain.gen.TxtWords;

/**
 * Memory in two tracks (brain/memory.py): short-term, written by code from what she perceives;
 * long-term, only what matters later, saved per save file. Compaction runs off the decision path.
 */
public final class Memory {
    public static final int BUDGET_CHARS = 900, VERBATIM_LINES = 12, COMPACT_BATCH = 8, SHORT_TERM_LINES = 8,
        INDEX_CHARS = 220, MAX_RECORDS = 40, MERGE_BATCH = 10, MAX_FACT_CHARS = 400, PIN_IMPORTANCE = 4;
    public static final double SHORT_TERM_S = 120.0, LONG_TERM_EVERY_S = 60.0;

    private static final Pattern BRACKETED = Pattern.compile("\\{[^{}]*\\}|\\[[^\\[\\]]*\\]");
    private static final Pattern CALL = Pattern.compile("\\b([a-z]+(?:_[a-z]+)*)\\(([^()]*)\\)");
    private static final Pattern COMPARE = Pattern.compile("(?<=[a-z_)])\\s*(<=|>=|==|!=|<|>)\\s*(?=-?\\d)");
    private static final Map<String, String> COMPARE_WORDS = Map.of("<", "below", "<=", "at most", ">", "above",
        ">=", "at least", "==", "at", "!=", "not");
    private static final Pattern SNAKE = Pattern.compile("\\b[a-z]+(?:_[a-z]+)+\\b");
    private static final Pattern HANDLE = Pattern.compile("\\b([PZBCVIDK])\\d+\\b");
    private static final Map<String, String> HANDLE_WORDS = Map.of("P", "the player", "Z", "a zombie", "B", "a building",
        "C", "a container", "V", "a car", "I", "an item", "D", "a door", "K", "a dead body");
    private static final Pattern JSON_KEYS = Pattern.compile(
        "\"(?:v|say|module|phases|plan|until|rules|target|params|abort_if|keep_mission|cue|memory_note)\"\\s*:");
    private static final Pattern QUOTES_BRACKETS = Pattern.compile("[\"{}\\[\\]]");
    private static final Pattern SPACES = Pattern.compile("\\s+");

    /** Plain words from whatever a line holds. */
    public static String clean(String text) {
        String previous = null;
        while (!text.equals(previous)) {
            previous = text;
            text = BRACKETED.matcher(text).replaceAll(" ");
        }
        text = JSON_KEYS.matcher(text).replaceAll(" ");
        text = COMPARE.matcher(text).replaceAll(m -> " " + COMPARE_WORDS.get(m.group(1)) + " ");
        text = CALL.matcher(text).replaceAll(m -> java.util.regex.Matcher.quoteReplacement(m.group(1) + " " + m.group(2)));
        text = SNAKE.matcher(text).replaceAll(m -> m.group(0).replace("_", " "));
        text = HANDLE.matcher(text).replaceAll(m -> HANDLE_WORDS.get(m.group(1)));
        text = QUOTES_BRACKETS.matcher(text).replaceAll("");
        return Py.strip(SPACES.matcher(text).replaceAll(" "), " ,;:");
    }

    public static String cleanLine(String line) {
        String[] p = Py.partition(line, ": ");
        if (p[1].isEmpty()) return clean(line);
        String words = clean(p[2]);
        return words.isEmpty() ? "" : p[0] + ": " + words;
    }

    public static final class Moment {
        public final String text;
        public final double at;
        public final double score;
        public final String key;

        Moment(String text, double at, double score, String key) {
            this.text = text;
            this.at = at;
            this.score = score;
            this.key = key;
        }
    }

    public static final class Record {
        public String kind;
        public String text;
        public int importance;
        public double at;
        public int affinity;
        public String title;

        public Record(String kind, String text, int importance, double at, int affinity, String title) {
            this.kind = kind;
            this.text = text;
            this.importance = importance;
            this.at = at;
            this.affinity = affinity;
            this.title = title;
        }

        Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("kind", kind);
            out.put("text", text);
            out.put("importance", (long) importance);
            out.put("at", at);
            out.put("affinity", (long) affinity);
            out.put("title", title);
            return out;
        }
    }

    public static double wallTime() {
        return System.currentTimeMillis() / 1000.0;
    }

    public final int budget;
    public final double shortTermS;
    public List<Moment> shortTerm = new ArrayList<>();
    public List<Record> records = new ArrayList<>();
    public String facts = "";
    public List<Moment> moments = new ArrayList<>();
    public volatile boolean compacting = false;
    public File path;
    public double longShownAt = -LONG_TERM_EVERY_S;
    /** The clock records are stamped with: wall seconds by default; in the game, in-game hours (2026-11-13). */
    public java.util.function.DoubleSupplier stampClock = Memory::wallTime;
    public boolean worldStamps = false;
    /** The last talk, described (never quoted, so she does not echo it), and when it was (stampClock). */
    public String lastTalk = "";
    public double lastTalkAt = 0;
    /** What she did today, oldest first (game day = world hours / 24, the journal's day). "What have we done
     *  today?" after a day of jobs got "we've been moving, keeping safe" (2026-11-26), and her evening journal
     *  entry had no day to write about. Kept in the save. */
    public List<String> today = new ArrayList<>();
    /** What she saw him do today (2026-12-11: she should know what he has been doing, not only what she did):
     *  his crafting, building, looting, reading and the like, from the game, only what happened in her sight. */
    public List<String> heToday = new ArrayList<>();
    /** What he does a lot lately (the game's count over the last days of what she saw), one line; empty: nothing. */
    public String habits = "";
    public long todayDay = -1;
    static final int TODAY_MOST = 14, TODAY_CHARS = 150;
    /** True while a last talk from an earlier session is shown to her; cleared once the talk moves on. */
    public volatile boolean carried = false;
    /** The player's name as the game last gave it ("Jared Washburn"); "" until the game tells it. */
    public String player = "";
    /** The world this memory belongs to (Brain.worldId, kept in the save folder); "" for one from before
     *  2026-11-28, or outside the game. */
    public String world = "";

    double stamp() {
        return stampClock.getAsDouble();
    }

    public Memory() {
        this(BUDGET_CHARS, SHORT_TERM_S);
    }

    public Memory(int budget, double shortTermS) {
        this.budget = budget;
        this.shortTermS = shortTermS;
    }

    @SuppressWarnings("unchecked")
    public void use(File newPath) {
        if (newPath.equals(path)) return;
        path = newPath;
        records = new ArrayList<>();
        facts = "";
        lastTalk = "";
        lastTalkAt = 0;
        today = new ArrayList<>();
        heToday = new ArrayList<>();
        todayDay = -1;
        carried = false;
        player = "";
        world = "";
        try {
            Map<String, Object> data = (Map<String, Object>) Py.loads(Files.readString(newPath.toPath(), StandardCharsets.UTF_8));
            Object list = data.get("records");
            if (list instanceof List<?> l) {
                for (Object o : l) {
                    Map<String, Object> r = (Map<String, Object>) o;
                    double at = r.get("at") == null ? stamp() : Py.toDouble(r.get("at"));
                    if (worldStamps && at > 1e6) at = 0;   // stamped in wall seconds before 2026-11-13: oldest
                    records.add(new Record((String) r.get("kind"), (String) r.get("text"), (int) Py.toDouble(r.get("importance")),
                        at,
                        r.get("affinity") == null ? 0 : (int) Py.toDouble(r.get("affinity")),
                        r.get("title") instanceof String t ? t : ""));
                }
            }
            facts = data.get("facts") instanceof String f ? f : "";
            lastTalk = data.get("last_talk") instanceof String t ? t : "";
            lastTalkAt = data.get("last_talk_at") == null ? 0 : Py.toDouble(data.get("last_talk_at"));
            carried = !lastTalk.isEmpty();
            if (data.get("today") instanceof List<?> t) for (Object o : t) if (o instanceof String line) today.add(line);
            if (data.get("he_today") instanceof List<?> t) for (Object o : t) if (o instanceof String line) heToday.add(line);
            todayDay = data.get("today_day") == null ? -1 : (long) Py.toDouble(data.get("today_day"));
            player = data.get("player") instanceof String p ? p : "";
            world = data.get("world") instanceof String w ? w : "";
        } catch (Exception ignored) {
            // no file yet, or unreadable: start empty, as Python does
        }
        longShownAt = -LONG_TERM_EVERY_S;
    }

    public synchronized void save() {
        if (path == null) return;
        try {
            path.getParentFile().mkdirs();
            List<Object> list = new ArrayList<>();
            for (Record r : records) list.add(r.toJson());
            Map<String, Object> data = new LinkedHashMap<>();
            data.put("v", 1L);
            data.put("facts", facts);
            data.put("records", list);
            data.put("last_talk", lastTalk);
            data.put("last_talk_at", lastTalkAt);
            data.put("today", today);
            data.put("he_today", heToday);
            data.put("today_day", todayDay);
            if (!player.isEmpty()) data.put("player", player);
            if (!world.isEmpty()) data.put("world", world);
            File temp = new File(path.getPath().replaceAll("\\.json$", "") + ".tmp");
            Files.writeString(temp.toPath(), JsonPretty.dumps(data, 1), StandardCharsets.UTF_8);
            Files.move(temp.toPath(), path.toPath(), StandardCopyOption.REPLACE_EXISTING);
        } catch (Exception exc) {
            Log.error("memory", "could not save " + path + ": " + exc);
        }
    }

    public void note(String text, double now) {
        note(text, now, "");
    }

    public synchronized void note(String text, double now, String key) {
        if (text == null || text.isEmpty()) return;
        List<Moment> kept = new ArrayList<>();
        for (Moment m : shortTerm) if (key.isEmpty() || !m.key.equals(key)) kept.add(m);
        kept.add(new Moment(text, now, 1.0, key));
        shortTerm = kept.size() > SHORT_TERM_LINES ? new ArrayList<>(kept.subList(kept.size() - SHORT_TERM_LINES, kept.size())) : kept;
    }

    public void addShortTerm(String text, double now) {
        note(cleanLine(text), now);
    }

    public synchronized Record remember(String kind, String text, int importance, int affinity, String title) {
        return remember(kind, text, importance, affinity, title, "");
    }

    /**
     * replaces: the title of an earlier memory this one changes ("we meet at the church now", over "meeting at the
     * red barn"); that one is forgotten. Home is one place: a new home record replaces every older one. She held
     * two meeting spots and four homes at once (2026-11-26).
     */
    public synchronized Record remember(String kind, String text, int importance, int affinity, String title, String replaces) {
        text = clean(text);
        if (text.isEmpty()) return null;
        for (Record r : records) {
            if (r.kind.equals(kind) && r.text.equals(text)) {
                r.at = stamp();
                return r;
            }
        }
        String gone = replaces == null ? "" : clean(replaces).toLowerCase();
        List<Record> kept = new ArrayList<>();
        for (Record r : records) {
            boolean old = kind.equals("home") && r.kind.equals("home")
                || !gone.isEmpty() && !r.title.isEmpty() && r.title.toLowerCase().equals(gone);
            if (old) Log.info("memory", "forgotten, replaced: [" + r.kind + "] " + r.text);
            else kept.add(r);
        }
        records = kept;
        Record record = new Record(kind, Py.cut(text, MAX_FACT_CHARS), importance, stamp(), affinity,
            Py.cut(clean(title == null ? "" : title), 40));
        records.add(record);
        save();
        Log.info("memory", "long-term memory: [" + kind + " " + importance + "] " + record.text);
        return record;
    }

    private static final Pattern NAME_IS = Pattern.compile(
        "\\bplayer's name is ([A-Z][\\p{L}'-]+)|\\b([A-Z][\\p{L}'-]+) is the player's name");

    /**
     * The player's name as the game gives it now. A new character in the same world (he died and came back as
     * someone else: the story greets him "do you look a bit different?") keeps what she remembers, under his new
     * name: she went on calling Andrew "Jared", and her notes said "Andrew is another name Jared uses" (2026-11-27).
     * Returns the earlier name when it was replaced, else "".
     */
    public synchronized String setPlayer(String name) {
        name = name == null ? "" : Py.strip(name);
        if (name.isEmpty() || name.equals(player)) return "";
        String noted = player;
        if (noted.isEmpty()) {   // a memory from before names were kept: the name she noted, if any
            for (String text : allTexts()) {
                java.util.regex.Matcher m = NAME_IS.matcher(text);
                if (m.find()) {
                    noted = m.group(1) != null ? m.group(1) : m.group(2);
                    break;
                }
            }
        }
        final String before = noted, now = name;
        player = name;
        String oldFirst = before.isEmpty() ? "" : Py.split(before).get(0);
        String newFirst = Py.split(name).get(0);
        if (oldFirst.isEmpty() || oldFirst.equalsIgnoreCase(newFirst)) {
            save();
            return "";
        }
        java.util.function.UnaryOperator<String> swap = t -> {
            if (!before.equals(oldFirst)) t = t.replace(before, now);
            return Pattern.compile("\\b" + Pattern.quote(oldFirst) + "\\b").matcher(t).replaceAll(java.util.regex.Matcher.quoteReplacement(newFirst));
        };
        // A note that only said both names are his reads "Andrew is another name Andrew uses" now: dropped.
        List<String> sentences = new ArrayList<>();
        for (String sentence : swap.apply(facts).split("(?<=[.!?])\\s+")) {
            int times = 0;
            java.util.regex.Matcher m = Pattern.compile("\\b" + Pattern.quote(newFirst) + "\\b").matcher(sentence);
            while (m.find()) times++;
            if (!(times >= 2 && sentence.toLowerCase().contains("name"))) sentences.add(sentence);
        }
        facts = String.join(" ", sentences).trim();
        for (Record r : records) {
            r.text = swap.apply(r.text);
            r.title = swap.apply(r.title);
        }
        lastTalk = swap.apply(lastTalk);
        today.replaceAll(swap);
        heToday.replaceAll(swap);
        // What he was called stays known: asked "what was I called before?", she said "you were always Andrew".
        records.add(new Record("fact", "He went by " + oldFirst + " before; he is " + newFirst + " now.", 3, stamp(), 0,
            "his name before"));
        save();
        Log.info("memory", "the player is " + name + " now (was " + before + "): her memory renamed");
        return before;
    }

    private List<String> allTexts() {
        List<String> texts = new ArrayList<>();
        texts.add(facts);
        for (Record r : records) texts.add(r.text);
        return texts;
    }

    /** Marks a memory with no world yet as this world's (a fresh one, or one from before worlds were marked). */
    public synchronized void claimWorld(String id) {
        if (id == null || id.isEmpty() || id.equals(world)) return;
        world = id;
        save();
    }

    public synchronized void addRelationship(String text, double now, double score) {
        text = cleanLine(text);
        if (text.isEmpty()) return;
        if (text.startsWith("Note: ")) {
            remember("note", text.substring(6), 2, 0, "");
            return;
        }
        moments.add(new Moment(text, now, score, ""));
    }

    public synchronized void expire(double now) {
        List<Moment> kept = new ArrayList<>();
        for (Moment m : shortTerm) if (now - m.at <= shortTermS) kept.add(m);
        shortTerm = kept;
    }

    public synchronized boolean wantsLongTerm(double now, boolean playerSpoke) {
        if (records.isEmpty() && facts.isEmpty()) return false;
        return playerSpoke || now - longShownAt >= LONG_TERM_EVERY_S;
    }

    private List<Record> ranked() {
        List<Record> ranked = new ArrayList<>(records);
        // sorted(key=(importance, at), reverse=True): stable on ties, as Python's reverse sort
        ranked.sort(Comparator.comparingInt((Record r) -> r.importance).thenComparingDouble(r -> r.at).reversed());
        return ranked;
    }

    public synchronized String index() {
        List<String> parts = new ArrayList<>();
        int used = 0;
        for (Record r : ranked()) {
            String words = !r.title.isEmpty() ? r.title : Py.rstrip(String.join(" ", Py.split(r.text).subList(0, Math.min(6, Py.split(r.text).size()))), ".,");
            if (used + words.length() + 2 > INDEX_CHARS) break;
            parts.add(words);
            used += words.length() + 2;
        }
        if (!facts.isEmpty() && used < INDEX_CHARS - 20) parts.add("notes about the player");
        return String.join("; ", parts);
    }

    /** The game day now: a new day starts an empty list. */
    public synchronized void setDay(long day) {
        if (day < 0 || day == todayDay) return;
        todayDay = day;
        today.clear();
        heToday.clear();
    }

    /** One thing she did today ("filled 2 troughs with water"). */
    public synchronized void didToday(String text) {
        if (text == null || text.isBlank() || todayDay < 0) return;
        String t = Py.cut(text.replaceFirst("^you ", ""), TODAY_CHARS);
        if (!today.isEmpty() && today.get(today.size() - 1).equals(t)) return;
        today.add(t);
        while (today.size() > TODAY_MOST) today.remove(0);
    }

    /** One thing she saw him do today ("built a wooden wall"). */
    public synchronized void heDidToday(String text) {
        if (text == null || text.isBlank() || todayDay < 0) return;
        String t = Py.cut(text, TODAY_CHARS);
        if (!heToday.isEmpty() && heToday.get(heToday.size() - 1).equals(t)) return;
        heToday.add(t);
        while (heToday.size() > TODAY_MOST) heToday.remove(0);
    }

    public synchronized String render(double now, boolean longTerm) {
        List<String> lines = new ArrayList<>();
        List<Moment> recent = new ArrayList<>();
        for (Moment m : shortTerm) if (now - m.at <= shortTermS) recent.add(m);
        if (!recent.isEmpty()) {
            lines.add("Recently (the last " + Py.f0(shortTermS) + " s; older is forgotten):");
            for (Moment m : recent) lines.add("  " + Py.f0(now - m.at) + " s ago: " + m.text);
        }
        if (!today.isEmpty()) lines.add("Today so far (what you did, oldest first; what you have on you now is the carrying list, not this): " + String.join("; ", today) + ".");
        if (!heToday.isEmpty()) {
            lines.add("Today so far, what you saw the player do (oldest first): " + String.join("; ", heToday) + ".");
        }
        if (!habits.isEmpty()) lines.add("What the player does a lot lately (what you have seen): " + habits + ".");
        if (carried && !lastTalk.isEmpty()) {
            lines.add("Last time you and the player talked (" + agoWords(stamp() - lastTalkAt) + "): " + lastTalk
                + " (your recollection, not their words)");
        }
        List<Record> pinned = new ArrayList<>();
        for (Record r : records) if (r.importance >= PIN_IMPORTANCE) pinned.add(r);
        if (longTerm && (!records.isEmpty() || !facts.isEmpty())) {
            longShownAt = now;
            lines.add("Long-term memory (what happened before; not orders for now):");
            List<String> texts = new ArrayList<>();
            if (!facts.isEmpty()) texts.add("About the player: " + facts);
            // With its title, which "replaces" names when a new memory changes it (2026-11-28).
            for (Record r : ranked()) texts.add(r.text + (r.title.isEmpty() ? "" : " (" + r.title + ")"));
            int used = 0;
            for (String t : texts) {
                if (used + t.length() + 5 > budget) break;
                lines.add("  - " + t);
                used += t.length() + 5;
            }
        } else if (!records.isEmpty() || !facts.isEmpty()) {
            lines.add("Long-term memory holds (details when the player speaks): " + index() + ".");
            for (Record r : pinned) lines.add("  - " + r.text);
        }
        return String.join("\n", lines);
    }

    /** The last talk, described, and when it was. */
    public synchronized void setLastTalk(String text, double at) {
        lastTalk = Py.cut(clean(text), MAX_FACT_CHARS);
        lastTalkAt = at;
        save();
    }

    /** How long ago, in game hours when the stamps are in-game hours. */
    String agoWords(double gap) {
        if (!worldStamps) return "earlier";
        if (gap < 1) return "less than an hour ago";
        if (gap < 24) return "about " + Math.round(gap) + " hour" + (Math.round(gap) == 1 ? "" : "s") + " ago";
        long days = Math.round(gap / 24);
        return "about " + days + " day" + (days == 1 ? "" : "s") + " ago";
    }

    public synchronized boolean needsCompaction() {
        return !compacting && (moments.size() > VERBATIM_LINES || records.size() > MAX_RECORDS);
    }

    /** Run off the decision path. summarize(system, user) returns the text. */
    public void compact(BiFunction<String, String, String> summarize) {
        if (!needsCompaction()) return;
        compacting = true;
        try {
            if (moments.size() > VERBATIM_LINES) summariseTalk(summarize);
            if (records.size() > MAX_RECORDS) mergeRecords(summarize);
        } catch (Exception exc) {
            Log.warn("memory", "compaction failed: " + exc);
        } finally {
            compacting = false;
        }
    }

    // The LLM call runs without the lock, so the brain keeps rendering meanwhile; the result is
    // applied under it.
    private void summariseTalk(BiFunction<String, String, String> summarize) {
        List<Moment> batch;
        String user;
        synchronized (this) {
            batch = new ArrayList<>(moments.subList(0, Math.min(COMPACT_BATCH, moments.size())));
            List<String> texts = new ArrayList<>();
            for (Moment m : batch) texts.add(m.text);
            user = "Existing notes: " + (facts.isEmpty() ? "none" : facts) + "\nOlder lines:\n" + String.join("\n", texts);
        }
        String notes = clean(Py.strip(summarize.apply(TxtWords.COMPACT_SYSTEM, user)));
        synchronized (this) {
            if (Py.strip(notes, " .").toLowerCase().equals("none")) notes = facts.isEmpty() ? " " : facts;
            if (!notes.isEmpty()) {
                facts = Py.cut(Py.strip(notes), MAX_FACT_CHARS);
                moments = new ArrayList<>(moments.subList(Math.min(batch.size(), moments.size()), moments.size()));
                save();
            }
        }
    }

    private void mergeRecords(BiFunction<String, String, String> summarize) {
        List<Record> batch;
        List<String> texts = new ArrayList<>();
        synchronized (this) {
            List<Record> loose = new ArrayList<>();
            for (Record r : records) if (r.importance < PIN_IMPORTANCE) loose.add(r);
            loose.sort(Comparator.comparingInt((Record r) -> r.importance).thenComparingDouble(r -> r.at));
            batch = new ArrayList<>(loose.subList(0, Math.min(MERGE_BATCH, loose.size())));
            if (batch.size() < 2) return;
            for (Record r : batch) texts.add(r.text);
        }
        String merged = clean(Py.strip(summarize.apply(TxtWords.MERGE_SYSTEM, String.join("\n", texts))));
        synchronized (this) {
            if (!merged.isEmpty()) {
                Map<Record, Boolean> gone = new IdentityHashMap<>();
                for (Record r : batch) gone.put(r, true);
                List<Record> kept = new ArrayList<>();
                for (Record r : records) if (!gone.containsKey(r)) kept.add(r);
                kept.add(new Record("merged", Py.cut(merged, MAX_FACT_CHARS), 2, stamp(), 0, ""));
                records = kept;
                save();
            }
        }
    }
}
