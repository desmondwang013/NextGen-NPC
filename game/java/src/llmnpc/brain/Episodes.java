package llmnpc.brain;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import llmnpc.brain.Body.Entity;
import llmnpc.brain.Body.Snapshot;

/**
 * Turning what happens into memories (brain/episodes.py). Facts come from the game (kills with
 * the killer, bandages with who applied them); nothing here reads the player's words.
 */
public final class Episodes {
    static final double ON_TILES = 2.5, KILL_MATCH_TILES = 2.5, LEFT_SIGHT_WAIT_S = 2.0, OUT_OF_SIGHT_TILES = 25.0,
        ROUTE_EVERY_S = 10.0, ROUTE_MIN_TILES = 6.0, HURT_DROP = 0.05;
    static final Map<String, String> KILLERS = Map.of("her", "you", "player", "the player", "other", "someone", "none", "something");

    public final Memory memory;
    public Function<String, String> handleOf = key -> null;
    Map<String, double[]> zombies = new LinkedHashMap<>();
    List<double[]> vanished = new ArrayList<>();   // when, x, y
    long takenKills = -1;
    long takenCare = -1;
    String inside = "";
    List<double[]> route = new ArrayList<>();      // when, x, y
    Double health = null;
    boolean playerAlive = true;
    boolean started = false;

    public Episodes(Memory memory) {
        this.memory = memory;
    }

    static double dist(double x1, double y1, double x2, double y2) {
        return Math.hypot(x1 - x2, y1 - y2);
    }

    public void observe(Snapshot snap, double now) {
        if (!snap.alive) return;
        Map<String, double[]> seen = new LinkedHashMap<>();
        for (Entity e : snap.entities) if (e.kind.equals("Z")) seen.put(e.key, new double[]{e.x, e.y});
        if (takenKills < 0) {
            long k = 0, c = 0;
            for (Object[] row : snap.kills) k = Math.max(k, ((Number) row[0]).longValue());
            for (Object[] row : snap.care) c = Math.max(c, ((Number) row[0]).longValue());
            takenKills = k;
            takenCare = c;
        } else if (started) {
            for (Map.Entry<String, double[]> e : zombies.entrySet()) {
                if (!seen.containsKey(e.getKey())) vanished.add(new double[]{now, e.getValue()[0], e.getValue()[1]});
            }
            kills(snap, now);
            care(snap);
            leftSight(snap, now);
            buildings(snap, now);
            hurt(snap, now);
            playerDeath(snap);
        }
        route(snap, now);
        zombies = seen;
        started = true;
        health = snap.health;
    }

    private void kills(Snapshot snap, double now) {
        for (Object[] row : snap.kills) {
            long number = ((Number) row[0]).longValue();
            String killer = (String) row[1];
            double x = Py.toDouble(row[2]), y = Py.toDouble(row[3]);
            if (number <= takenKills) continue;
            takenKills = number;
            List<double[]> kept = new ArrayList<>();
            for (double[] v : vanished) if (dist(v[1], v[2], x, y) > KILL_MATCH_TILES) kept.add(v);
            vanished = kept;
            double herGap = dist(x, y, snap.x, snap.y);
            if (herGap > OUT_OF_SIGHT_TILES && !killer.equals("her")) continue;
            String who = KILLERS.getOrDefault(killer, "something");
            memory.note(who + " killed a zombie " + Py.f0(herGap) + " tiles " + Narrator.compass(x - snap.x, y - snap.y), now);
            if (killer.equals("player") && herGap <= ON_TILES) {
                String hurt = snap.health < 0.6 ? " when you were hurt" : "";
                memory.remember("saved_by_player", "The player killed a zombie that was on you" + hurt + ".", 3, 2, "");
            } else if (killer.equals("her") && dist(x, y, snap.playerX, snap.playerY) <= ON_TILES) {
                memory.remember("saved_player", "You killed a zombie that was on the player.", 2, 1, "");
            }
        }
    }

    private void leftSight(Snapshot snap, double now) {
        List<double[]> keep = new ArrayList<>();
        for (double[] v : vanished) {
            if (now - v[0] < LEFT_SIGHT_WAIT_S) {
                keep.add(v);
                continue;
            }
            double gap = dist(v[1], v[2], snap.x, snap.y);
            if (gap <= OUT_OF_SIGHT_TILES) {
                String way = Narrator.compass(v[1] - snap.x, v[2] - snap.y);
                memory.note("a zombie went out of sight to the " + way + ", last seen " + Py.f0(gap) + " tiles off", now, "left:" + way);
            }
        }
        vanished = keep;
    }

    private void care(Snapshot snap) {
        for (Object[] row : snap.care) {
            long number = ((Number) row[0]).longValue();
            String doer = (String) row[1], patient = (String) row[2], part = (String) row[3];
            if (number <= takenCare) continue;
            takenCare = number;
            String where = part.replace("_", " ").toLowerCase();
            if (doer.equals("player") && patient.equals("her")) {
                memory.remember("bandaged_by_player", "The player bandaged your " + where + " when your health was "
                    + Py.f0(snap.health * 100) + ".", 3, 2, "");
            } else if (doer.equals("her") && patient.equals("player")) {
                bandagedPlayer();
            }
        }
    }

    public void bandagedPlayer() {
        memory.remember("bandaged_player", "You bandaged the player's wounds.", 2, 1, "");
    }

    public void healDone(boolean targetPlayer) {
        if (targetPlayer) bandagedPlayer();
    }

    private void buildings(Snapshot snap, double now) {
        Entity in = null;
        for (Entity e : snap.entities) if (e.kind.equals("B") && e.state.contains("you are inside")) { in = e; break; }
        String key = in != null ? in.key : "";
        if (key.equals(inside)) return;
        if (!inside.isEmpty()) {
            String handle = handleOf.apply(inside);
            memory.note("you left " + (handle != null && !handle.isEmpty() ? handle : "a building"), now);
        }
        if (in != null) {
            String handle = handleOf.apply(in.key);
            memory.note("you went into " + (handle != null && !handle.isEmpty() ? handle + " " : "") + in.label, now);
        }
        inside = key;
    }

    private void route(Snapshot snap, double now) {
        if (!route.isEmpty() && now - route.get(route.size() - 1)[0] < ROUTE_EVERY_S) return;
        List<double[]> kept = new ArrayList<>();
        for (double[] p : route) if (now - p[0] <= memory.shortTermS) kept.add(p);
        kept.add(new double[]{now, snap.x, snap.y});
        route = kept;
        double[] first = route.get(0);
        double gap = dist(first[1], first[2], snap.x, snap.y);
        if (gap >= ROUTE_MIN_TILES) {
            memory.note("your route: " + Py.f0(gap) + " tiles " + Narrator.compass(snap.x - first[1], snap.y - first[2])
                + " over the last " + Py.f0(now - first[0]) + " s", now, "route");
        }
    }

    private void hurt(Snapshot snap, double now) {
        if (health != null && health - snap.health >= HURT_DROP) {
            memory.note("you were hurt, health now " + Py.f0(snap.health * 100), now, "hurt");
        }
    }

    private void playerDeath(Snapshot snap) {
        boolean alive = snap.playerHealth > 0;
        if (playerAlive && !alive) {
            memory.remember("player_died", snap.playerInSight ? "The player died once; you saw it happen." : "The player died once.", 4, 0, "");
        }
        playerAlive = alive;
    }
}
