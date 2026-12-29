package llmnpc.brain;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import llmnpc.brain.Body.Entity;
import llmnpc.brain.Contract.ModuleSpec;

/**
 * The handle registry (interpreter/handles.py): short stable names for everything actionable.
 * A handle keeps its meaning while the entity is known, and is never reused.
 */
public final class Handles implements Contract.Handles {
    public static final String PLAYER = "P1";
    public static final String PLAYER_KEY = "player";
    public static final Map<String, Double> REMEMBER_S = Map.of("Z", 30.0, "I", 3600.0, "C", 14400.0, "V", 14400.0,
        "B", 14400.0, "D", 14400.0, "K", 3600.0, "O", 14400.0);

    public static final class Known {
        public String handle;
        public String key;
        public String kind;
        public String label;
        public double x, y, z;
        public List<String> actions = new ArrayList<>();
        public String state = "";
        public double lastSeen;
        public boolean inView = true;
        public Set<String> members = new LinkedHashSet<>();
        public int count = 1;
        public double nearest, farthest;
        public boolean closing = false;
        public Map<String, Object> facts = new LinkedHashMap<>();
        public double firstSeen;
        public Map<String, Object> notes = new LinkedHashMap<>();
    }

    public final Map<String, Known> known = new LinkedHashMap<>();
    public final Map<String, String> byKey = new LinkedHashMap<>();
    public final Map<String, Integer> counters = new LinkedHashMap<>();
    public final Set<String> gone = new HashSet<>();

    private Known newItem(String kind, String key) {
        int n = counters.getOrDefault(kind, 0) + 1;
        counters.put(kind, n);
        Known item = new Known();
        item.handle = kind + n;
        item.key = key;
        item.kind = kind;
        known.put(item.handle, item);
        byKey.put(key, item.handle);
        return item;
    }

    /** Record a sighting: {Known, Boolean isNew}. */
    public Object[] see(Entity entity, double now) {
        String handle = byKey.get(entity.key);
        if (handle == null) {
            Known item = newItem(entity.kind, entity.key);
            item.label = entity.label;
            item.x = entity.x;
            item.y = entity.y;
            item.z = entity.z;
            item.actions = entity.actions;
            item.state = entity.state;
            item.lastSeen = now;
            item.firstSeen = now;
            item.facts = new LinkedHashMap<>(entity.facts);
            return new Object[]{item, true};
        }
        Known item = known.get(handle);
        item.x = entity.x;
        item.y = entity.y;
        item.z = entity.z;
        item.label = entity.label;
        item.actions = entity.actions;
        item.state = entity.state;
        item.lastSeen = now;
        item.inView = true;
        item.facts = new LinkedHashMap<>(entity.facts);
        return new Object[]{item, false};
    }

    /** A zombie group inherits the handle of the group it shares most with. */
    public Known seeGroup(Set<String> members, double now) {
        Known best = null;
        int bestShared = -1;
        for (Known k : known.values()) {
            if (!k.kind.equals("Z")) continue;
            int shared = 0;
            for (String m : k.members) if (members.contains(m)) shared++;
            if (shared > bestShared) {
                bestShared = shared;
                best = k;
            }
        }
        if (best != null && bestShared > 0) {
            best.members = new LinkedHashSet<>(members);
            best.lastSeen = now;
            best.inView = true;
            return best;
        }
        Known item = newItem("Z", "group:" + new TreeSet<>(members).first());
        item.label = "zombies";
        item.lastSeen = now;
        item.members = new LinkedHashSet<>(members);
        return item;
    }

    public void rekey(Known item, String key) {
        byKey.remove(item.key);
        item.key = key;
        byKey.put(key, item.handle);
    }

    /** What a dropped handle stood for: a plan made before may still name it (Interpreter.resolveTo). */
    public final Map<String, Known> lost = new java.util.HashMap<>();

    public void forget(String handle) {
        Known item = known.remove(handle);
        if (item != null) {
            byKey.remove(item.key);
            gone.add(handle);
            lost.put(handle, item);
        }
    }

    public List<Known> expire(double now) {
        List<Known> expired = new ArrayList<>();
        for (Known k : known.values()) {
            if (!k.inView && now - k.lastSeen > REMEMBER_S.getOrDefault(k.kind, 60.0)) expired.add(k);
        }
        for (Known item : expired) forget(item.handle);
        return expired;
    }

    public List<Known> things() {
        List<Known> out = new ArrayList<>();
        for (Known k : known.values()) if (!k.kind.equals("Z")) out.add(k);
        return out;
    }

    public List<Known> groups() {
        List<Known> out = new ArrayList<>();
        for (Known k : known.values()) if (k.kind.equals("Z") && k.inView) out.add(k);
        return out;
    }

    @Override
    public String kindOf(String handle) {
        Known item = known.get(handle);
        return item == null ? null : item.kind;
    }

    @Override
    public String whyNot(String handle, ModuleSpec spec) {
        if (handle.equals(PLAYER)) return spec.targets.contains("P") ? null : spec.name + " cannot target the player";
        if (gone.contains(handle)) return "target gone: " + handle;
        Known item = known.get(handle);
        if (item == null) return "unknown handle " + Py.repr(handle);
        // A thing marked with the step's own action is a target whatever its kind (a bag lying on the floor is an I
        // handle marked loot_container, 2026-12-28).
        if (!spec.targets.contains(item.kind) && !(spec.action != null && item.actions.contains(spec.action))) {
            return handle + " is the wrong kind of target";
        }
        if (spec.action != null && !item.actions.contains(spec.action)) {
            return spec.action + " is not allowed on " + handle + ": only things marked [" + spec.action + "] can be; "
                + "pick one of those or say you can't find one";
        }
        return null;
    }
}
