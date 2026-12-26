package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.TextStyle;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What a local knows of Knox Country (2026-12-08: "so she won't break too much immersion"), from the game's
 * own newspapers, radio and TV (docs/lore/knox_lore.md). "known" joins her persona; the news she has heard
 * follows the game's date, so on July 10 she still half believes it is flu and by July 20 she knows nobody is
 * coming. The mod ships media/llmnpc/lore/knox.json; no file, no lore (the recorded-session replay has none).
 */
public final class Lore {
    record News(int from, Integer to, String text) {}

    record Town(String name, double x, double y, double r) {}

    /** The lore of this session, or null. */
    public static volatile Lore active;

    final String known;
    final LocalDate dayZero;
    final List<News> news;
    final List<Town> towns = new ArrayList<>();

    Lore(String known, LocalDate dayZero, List<News> news) {
        this.known = known;
        this.dayZero = dayZero;
        this.news = news;
    }

    /**
     * Which town a spot is in, in words (2026-12-14: in Riverside she said "West Point's gone anyway": nothing told
     * her where she was). "" with no towns known.
     */
    public String townOf(double x, double y) {
        Town nearest = null;
        double best = Double.MAX_VALUE;
        for (Town t : towns) {
            double gap = Math.hypot(x - t.x, y - t.y) / t.r;   // in town radii, so a big town reaches further
            if (gap < best) {
                best = gap;
                nearest = t;
            }
        }
        if (nearest == null) return "";
        if (best <= 1.0) return nearest.name;
        double km = Math.max(1, Math.round((Math.hypot(x - nearest.x, y - nearest.y) - nearest.r) / 1000.0));
        return "out of town; the nearest town is " + nearest.name + ", about " + Py.f0(km) + " km to the "
            + Narrator.compass(nearest.x - x, nearest.y - y);
    }

    public static Lore load(File file) {
        try {
            if (file == null || !file.isFile()) return null;
            Object parsed = Py.loads(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            if (!(parsed instanceof Map<?, ?> m)) return null;
            LocalDate zero = LocalDate.parse(String.valueOf(m.containsKey("outbreak_day0") ? m.get("outbreak_day0") : "1993-07-09"));
            List<News> news = new ArrayList<>();
            if (m.get("news") instanceof List<?> l) {
                for (Object o : l) {
                    if (!(o instanceof Map<?, ?> n) || !(n.get("text") instanceof String t) || t.isBlank()) continue;
                    int from = n.get("from") instanceof Number f ? f.intValue() : 0;
                    Integer to = n.get("to") instanceof Number x ? x.intValue() : null;
                    news.add(new News(from, to, t.trim()));
                }
            }
            String known = m.get("known") instanceof String k ? k.trim() : "";
            Lore lore = new Lore(known, zero, news);
            if (m.get("towns") instanceof List<?> l) {
                for (Object o : l) {
                    if (o instanceof Map<?, ?> t && t.get("name") instanceof String name && t.get("x") instanceof Number x
                            && t.get("y") instanceof Number y) {
                        lore.towns.add(new Town(name, x.doubleValue(), y.doubleValue(),
                            t.get("r") instanceof Number r ? r.doubleValue() : 800));
                    }
                }
            }
            return lore;
        } catch (Exception e) {
            Log.warn("lore", "could not read " + file + ": " + e);
            return null;
        }
    }

    /** The persona with what she knows of home after it. */
    public Narrator.Profile apply(Narrator.Profile profile) {
        if (known.isEmpty()) return profile;
        return new Narrator.Profile(profile.id, profile.label, profile.persona + "\nWhat you know of home: " + known,
            profile.troubleLine, profile.traits);
    }

    /** "1993-07-15" from the game, or null. */
    static LocalDate date(String iso) {
        try {
            return iso == null || iso.isBlank() ? null : LocalDate.parse(iso.trim());
        } catch (Exception e) {
            return null;
        }
    }

    /** "Thursday, July 15, 1993". */
    public static String dateWords(String iso) {
        LocalDate d = date(iso);
        if (d == null) return "";
        return d.getDayOfWeek().getDisplayName(TextStyle.FULL, Locale.US) + ", "
            + d.getMonth().getDisplayName(TextStyle.FULL, Locale.US) + " " + d.getDayOfMonth() + ", " + d.getYear();
    }

    /** The news she has heard by this date, as one prompt line, or "". */
    public String newsBy(String iso) {
        LocalDate d = date(iso);
        if (d == null) return "";
        long day = ChronoUnit.DAYS.between(dayZero, d);
        List<String> heard = new ArrayList<>();
        for (News n : news) if (day >= n.from() && (n.to() == null || day <= n.to())) heard.add(n.text());
        if (heard.isEmpty()) return "";
        return "[what you have heard on the radio and TV by today, oldest first (you know nothing past today): "
            + String.join(" ", heard) + "]";
    }
}
