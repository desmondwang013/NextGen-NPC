package llmnpc.brain;

import java.util.LinkedHashMap;
import java.util.Map;
import llmnpc.brain.Body.Snapshot;

/**
 * Noticing the player (2026-12-16: he drove on dead tired and badly shaken and she said nothing; "You look like
 * shit. Do you want to rest before you drive?" costs little and is what makes her feel like someone who is there with
 * you and cares). The game's own readings of him (his moodles, already in her snapshot as his needs, and the car he
 * drives) are what she can see: here they become the one thing worth a word right now, most pressing first.
 */
public final class Notice {
    private Notice() {}

    /** "name:level,..." from the bridge (the game's moodle names: tired, panic, heavy_load ...), as a map; levels 1 to 4. */
    static Map<String, Integer> levels(String raw) {
        Map<String, Integer> out = new LinkedHashMap<>();
        if (raw == null || raw.isEmpty()) return out;
        for (String part : raw.split(",")) {
            int at = part.indexOf(':');
            if (at <= 0) continue;
            try {
                out.put(part.substring(0, at), (int) Double.parseDouble(part.substring(at + 1)));
            } catch (NumberFormatException ignored) {
                // not a reading
            }
        }
        return out;
    }

    private static final String[] HOW = { "", "a little ", "", "very ", "dangerously " };

    private static boolean due(Map<String, Double> noticedAt, String topic, double now, double again) {
        Double at = noticedAt.get(topic);
        return at == null || now - at >= again;
    }

    /** She sees how he is only from this close (2026-12-29: at home, she remarked on his driving while he was far
     *  away in his car: sees_player is a bare line of sight, with no reach to it). */
    static final double LOOK_TILES = 12.0, IN_HIS_CAR_TILES = 5.0;

    /**
     * The one thing about him worth a word now: {topic, what she notices}, or null. A topic comes up once, then not
     * again for `again` seconds. The wheel first: what is dangerous there matters most.
     */
    public static String[] pick(Snapshot s, Map<String, Double> noticedAt, double now, double again) {
        double gap = Math.hypot(s.playerX - s.x, s.playerY - s.y);
        if (gap > LOOK_TILES || Math.floor(s.playerZ) != Math.floor(s.z)) return null;
        Map<String, Integer> c = levels(s.playerCond);
        Map<String, Integer> d = levels(s.playerDrive);
        boolean withHim = (s.riding.equals("seated") || s.riding.equals("waiting")) && gap <= IN_HIS_CAR_TILES;
        boolean driving = d.getOrDefault("driver", 0) == 1 && d.getOrDefault("kph", 0) >= 5;
        if (driving && withHim) {
            int kph = d.getOrDefault("kph", 0);
            if (c.getOrDefault("drunk", 0) >= 2 && due(noticedAt, "drive_drunk", now, again)) {
                return new String[]{"drive_drunk", "he is driving drunk"};
            }
            if (c.getOrDefault("tired", 0) >= 3 && due(noticedAt, "drive_tired", now, again)) {
                return new String[]{"drive_tired", "he is driving though he looks ready to drop: " + HOW[Math.min(c.get("tired"), 4)] + "tired"
                    + (c.getOrDefault("panic", 0) >= 2 ? ", and shaken too" : "")};
            }
            if (c.getOrDefault("panic", 0) >= 3 && due(noticedAt, "drive_panic", now, again)) {
                return new String[]{"drive_panic", "he is driving badly shaken, his hands not steady on the wheel"};
            }
            if (c.getOrDefault("pain", 0) >= 3 && due(noticedAt, "drive_pain", now, again)) {
                return new String[]{"drive_pain", "he is driving in a lot of pain"};
            }
            if (kph >= 100 && due(noticedAt, "drive_fast", now, again)) {
                return new String[]{"drive_fast", "he is driving very fast, about " + (kph / 10 * 10) + " km/h"};
            }
            if (d.containsKey("fuel") && d.get("fuel") <= 10 && due(noticedAt, "drive_fuel", now, again)) {
                return new String[]{"drive_fuel", "the car's fuel gauge is nearly on empty (about " + d.get("fuel") + "%)"};
            }
            if (d.getOrDefault("dark", 0) == 1 && d.getOrDefault("lights", 1) == 0 && kph >= 15 && due(noticedAt, "drive_dark", now, again)) {
                return new String[]{"drive_dark", "he is driving in the dark with the headlights off"};
            }
        }
        String[][] onFoot = {
            { "drunk", "2", "he is drunk" },
            { "tired", "3", "he looks dead on his feet, %stired" },
            { "pain", "3", "he is in a lot of pain and it shows" },
            { "sick", "2", "he looks sick" },
            { "hypothermia", "2", "he is shivering with cold" },
            { "hyperthermia", "2", "he is overheating, flushed and sweating" },
            { "hungry", "3", "he looks %shungry, he has not eaten in too long" },
            { "thirst", "3", "he looks %sthirsty" },
            { "panic", "3", "he looks badly shaken, though nothing is on you right now" },
            { "endurance", "3", "he is %sout of breath and needs a moment" },
            { "heavy_load", "3", "he is carrying far too much, it is wearing him down" },
            { "wet", "3", "he is soaked through" },
            { "has_a_cold", "2", "he has a cold: sneezing, coughing" },
            { "unhappy", "3", "he looks really low" },
            { "stress", "3", "he is wound tight, on edge" } };
        for (String[] t : onFoot) {
            int level = c.getOrDefault(t[0], 0);
            if (level < Integer.parseInt(t[1]) || !due(noticedAt, t[0], now, again)) continue;
            if (driving && (t[0].equals("panic") || t[0].equals("endurance") || t[0].equals("heavy_load"))) continue;
            return new String[]{t[0], t[2].contains("%s") ? String.format(t[2], HOW[Math.min(level, 4)]) : t[2]};
        }
        return null;
    }
}
