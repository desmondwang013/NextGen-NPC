package llmnpc.brain;

import java.util.ArrayList;
import java.util.List;
import llmnpc.brain.Body.Entity;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Body.Sound;

/** The perception filter (interpreter/perception.py): what the NPC can sense, and nothing else. */
public final class Perception {
    private Perception() {}

    public static final double SIGHT_RANGE = 30.0;
    public static final double HEARING_RANGE = 200.0;
    public static final double GROUP_TILES = 5.0;

    public static double distance(double x1, double y1, double x2, double y2) {
        return Math.hypot(x2 - x1, y2 - y1);
    }

    public static List<Entity> seenEntities(Snapshot snap) {
        List<Entity> out = new ArrayList<>();
        for (Entity e : snap.entities) if (e.inSight && distance(snap.x, snap.y, e.x, e.y) <= SIGHT_RANGE) out.add(e);
        return out;
    }

    public static List<Sound> heardSounds(Snapshot snap) {
        List<Sound> out = new ArrayList<>();
        for (Sound s : snap.sounds) if (distance(snap.x, snap.y, s.x(), s.y()) <= HEARING_RANGE) out.add(s);
        return out;
    }

    /** Chain zombies standing close together into groups (same order as the Python version). */
    public static List<List<Entity>> groupZombies(List<Entity> zombies) {
        List<Entity> left = new ArrayList<>(zombies);
        List<List<Entity>> groups = new ArrayList<>();
        while (!left.isEmpty()) {
            List<Entity> group = new ArrayList<>();
            group.add(left.remove(left.size() - 1));
            boolean grew = true;
            while (grew) {
                grew = false;
                for (Entity other : new ArrayList<>(left)) {
                    boolean near = false;
                    for (Entity m : group) if (distance(other.x, other.y, m.x, m.y) <= GROUP_TILES) { near = true; break; }
                    if (near) {
                        group.add(other);
                        left.remove(other);
                        grew = true;
                    }
                }
            }
            groups.add(group);
        }
        return groups;
    }
}
