package llmnpc;

import java.util.ArrayList;
import java.util.List;
import me.zed_0xff.zombie_buddy.Exposer;
import zombie.iso.BuildingDef;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.IsoWorld;
import zombie.iso.RoomDef;
import zombie.iso.objects.IsoDoor;

/**
 * Where a new game's Amy waits to be found (Phase 5, 2026-11-15): a random house near where the
 * player starts, her room in it, its outside doors locked; the bridge (LLMNPC_Bridge, story) puts her
 * there once the house is loaded, sets zombies about it, calls for help on the radio and marks the map.
 * Uses the map's building list (IsoMetaGrid), so a site can be chosen before the house is loaded.
 */
@Exposer.LuaClass
public final class NpcSite {
    static final int NEAREST_TILES = 60;
    static final int FURTHEST_TILES = 220;
    private static final java.util.Set<String> HOME_ROOMS = java.util.Set.of("bedroom", "livingroom", "kitchen", "bathroom");

    private NpcSite() {}

    /** A house between NEAREST and FURTHEST tiles from this spot: "x,y,z" of her room, or "" if none. */
    public static String choose(double px, double py) {
        List<RoomDef> rooms = new ArrayList<>();
        for (BuildingDef building : IsoWorld.instance.getMetaGrid().getBuildings()) {
            double cx = building.getX() + building.getW() / 2.0, cy = building.getY() + building.getH() / 2.0;
            double gap = Math.hypot(cx - px, cy - py);
            if (gap < NEAREST_TILES || gap > FURTHEST_TILES) continue;
            if (building.isHasBeenVisited() || building.isUserDefined()) continue;   // his, or a story house
            int n = building.getRooms().size();
            if (n < 3 || n > 14) continue;
            RoomDef best = null;
            int homeLike = 0;
            for (RoomDef room : building.getRooms()) {
                if (!HOME_ROOMS.contains(room.getName())) continue;
                homeLike++;
                if (room.getZ() != 0) continue;
                if (best == null || room.getName().equals("bedroom") || room.getName().equals("livingroom") && !best.getName().equals("bedroom")) {
                    best = room;
                }
            }
            if (best != null && homeLike >= 2 && best.getArea() >= 6) rooms.add(best);
        }
        if (rooms.isEmpty()) return "";
        RoomDef room = rooms.get((int) (Math.random() * rooms.size()));
        int x = (room.getX() + room.getX2()) / 2, y = (room.getY() + room.getY2()) / 2;
        System.out.println("[LLMNPC] site: " + room.getName() + " at " + x + "," + y + " (" + rooms.size() + " houses to choose from)");
        return x + "," + y + "," + room.getZ();
    }

    /** A free square in the room at this spot, once loaded: "x,y,z", or "" (not loaded, or no room). */
    public static String freeSpot(int x, int y, int z) {
        IsoGridSquare here = IsoWorld.instance.getCell().getGridSquare(x, y, z);
        if (here == null) return "";
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        IsoGridSquare free = room == null ? null : room.getFreeSquare();
        if (free == null && here.isFree(false)) free = here;
        return free == null ? "" : free.getX() + "," + free.getY() + "," + free.getZ();
    }

    /** Locks the outside doors of the building at this spot (loaded squares only); how many it locked. */
    public static int lockOutside(int x, int y, int z) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        if (room == null || room.getBuilding() == null) return 0;
        int locked = 0;
        for (RoomDef r : room.getBuilding().getRooms()) {
            for (int sx = r.getX() - 1; sx <= r.getX2(); sx++) {
                for (int sy = r.getY() - 1; sy <= r.getY2(); sy++) {
                    IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(sx, sy, r.getZ());
                    if (sq == null) continue;
                    for (int i = 0; i < sq.getObjects().size(); i++) {
                        IsoObject o = sq.getObjects().get(i);
                        if (o instanceof IsoDoor door && door.isExterior() && !door.isLocked()) {
                            if (door.IsOpen()) door.ToggleDoorSilent();
                            door.setIsLocked(true);
                            door.setLockedByKey(true);
                            locked++;
                        }
                    }
                }
            }
        }
        System.out.println("[LLMNPC] site: locked " + locked + " outside doors");
        return locked;
    }

    /**
     * The outside door of her house nearest (tx, ty), unlocked and opened: she comes out to fight beside him
     * (2026-11-28). "x,y,z" of the door's square, or "" when none is loaded.
     */
    public static String openDoorNear(int x, int y, int z, double tx, double ty) {
        IsoDoor best = null;
        double bestGap = Double.MAX_VALUE;
        for (IsoDoor door : outsideDoors(x, y, z)) {
            double gap = Math.hypot(door.getSquare().getX() + 0.5 - tx, door.getSquare().getY() + 0.5 - ty);
            if (gap < bestGap) {
                best = door;
                bestGap = gap;
            }
        }
        if (best == null) return "";
        // a door the map left barricaded: the boards come off, or she could never come out (Brandenburg, 2026-11-28)
        for (zombie.iso.objects.IsoBarricade bar : new zombie.iso.objects.IsoBarricade[] {best.getBarricadeOnSameSquare(), best.getBarricadeOnOppositeSquare()}) {
            if (bar != null && bar.getSquare() != null) bar.getSquare().transmitRemoveItemFromSquare(bar);
        }
        best.setIsLocked(false);
        best.setLockedByKey(false);
        if (!best.IsOpen()) best.ToggleDoorSilent();
        return best.getSquare().getX() + "," + best.getSquare().getY() + "," + best.getSquare().getZ();
    }

    // ---------------------------------------------------------------- her herd (2026-11-28)

    /**
     * The dead set round her house at the start: deaf (RespondToSound skipped, HerdDeaf patch) until she comes out,
     * so no alarm, gunshot or other noise draws them off; the bridge walks them back to their spots when they stray.
     */
    private static final java.util.Set<zombie.characters.IsoZombie> herd =
        java.util.Collections.newSetFromMap(new java.util.WeakHashMap<>());

    public static void leash(zombie.characters.IsoZombie zombie) {
        if (zombie != null) herd.add(zombie);
    }

    public static void unleashAll() {
        herd.clear();
    }

    public static boolean deaf(Object zombie) {
        return !herd.isEmpty() && herd.contains(zombie);
    }

    /** True when the player has been in the building at this spot, or built or claimed rooms there: never her house. */
    public static boolean visited(int x, int y, int z) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef b = room == null ? null : room.getBuilding();
        if (b == null) return true;
        return b.isHasBeenVisited() || b.isUserDefined();
    }

    /** House alarms off for every building within this many tiles of the spot (hers too); how many were armed. */
    public static int silenceAround(int x, int y, int tiles) {
        int n = 0;
        for (BuildingDef b : IsoWorld.instance.getMetaGrid().getBuildings()) {
            double gap = Math.hypot(b.getX() + b.getW() / 2.0 - x, b.getY() + b.getH() / 2.0 - y);
            if (gap <= tiles + Math.max(b.getW(), b.getH()) / 2.0 && b.isAlarmed()) {
                b.setAlarmed(false);
                n++;
            }
        }
        if (n > 0) System.out.println("[LLMNPC] site: " + n + " house alarms switched off round her house");
        return n;
    }

    /**
     * Where her herd stands (clustered in her yard): outdoor squares a walk of at most reach tiles from the
     * outside door nearest the street, every step open (no wall or fence between); "x,y;x,y", spread over that
     * patch, the same each time for the same yard.
     */
    public static String herdSpots(int x, int y, int z, int count, int reach) {
        zombie.iso.IsoCell cell = IsoWorld.instance.getCell();
        IsoGridSquare start = null;
        int bestRoad = -1;
        for (IsoDoor d : outsideDoors(x, y, z)) {
            IsoGridSquare a = d.getSquare();
            IsoGridSquare o = cell.getGridSquare(a.getX() - (d.getNorth() ? 0 : 1), a.getY() - (d.getNorth() ? 1 : 0), a.getZ());
            IsoGridSquare out = a.getRoom() == null ? a : o;
            if (out == null || out.getRoom() != null) continue;
            int road = streetsNear(out, 25);
            if (road > bestRoad) {
                bestRoad = road;
                start = out;
            }
        }
        if (start == null) return yardSpots(x, y, z, count, 3);
        java.util.List<IsoGridSquare> patch = new ArrayList<>();
        java.util.Map<IsoGridSquare, Integer> steps = new java.util.HashMap<>();
        java.util.ArrayDeque<IsoGridSquare> open = new java.util.ArrayDeque<>();
        steps.put(start, 0);
        open.add(start);
        int[][] dirs = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!open.isEmpty()) {
            IsoGridSquare s = open.poll();
            int d = steps.get(s);
            if (s.isFree(false) && d >= 1) patch.add(s);
            if (d >= reach) continue;
            for (int[] st : dirs) {
                IsoGridSquare n = cell.getGridSquare(s.getX() + st[0], s.getY() + st[1], s.getZ());
                if (n == null || steps.containsKey(n) || n.getRoom() != null || n.isWaterSquare() || !n.isSolidFloor() || s.isBlockedTo(n)) continue;
                steps.put(n, d + 1);
                open.add(n);
            }
        }
        StringBuilder out = new StringBuilder();
        if (patch.isEmpty()) return yardSpots(x, y, z, count, 3);
        for (int i = 0; i < count; i++) {
            IsoGridSquare s = patch.get((int) ((long) i * patch.size() / count));
            out.append(s.getX()).append(',').append(s.getY()).append(';');
        }
        return out.toString();
    }

    private static int streetsNear(IsoGridSquare from, int tiles) {
        int n = 0;
        for (int dx = -tiles; dx <= tiles; dx += 2) {
            for (int dy = -tiles; dy <= tiles; dy += 2) {
                IsoGridSquare s = IsoWorld.instance.getCell().getGridSquare(from.getX() + dx, from.getY() + dy, 0);
                IsoObject floor = s == null ? null : s.getFloor();
                if (floor != null && floor.getSprite() != null && floor.getSprite().getName() != null && floor.getSprite().getName().contains("street")) {
                    n += Math.max(1, tiles - Math.abs(dx) - Math.abs(dy));
                }
            }
        }
        return n;
    }

    // ---------------------------------------------------------------- the sealed house (2026-11-28)

    /** Her house while she is shut in: the dead cannot break it (SealedHouse patches their thumps). */
    private static volatile BuildingDef sealed = null;

    /** Seals the house at this spot against the dead's thumping, until unseal(). */
    public static void seal(int x, int y, int z) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef building = room == null ? null : room.getBuilding();
        if (building == null || building == sealed) return;
        sealed = building;
        System.out.println("[LLMNPC] site: house sealed against the dead");
    }

    public static void unseal() {
        if (sealed != null) System.out.println("[LLMNPC] site: house open to the dead again");
        sealed = null;
    }

    /** For the patches: true when a zombie thumps a door, window or barricade of the sealed house (skip it). */
    public static boolean sealedAgainst(Object target, Object thumper) {
        BuildingDef house = sealed;
        if (house == null || !(thumper instanceof zombie.characters.IsoZombie) || !(target instanceof IsoObject object)) return false;
        IsoGridSquare sq = object.getSquare();
        if (sq == null) return false;
        // a door or window stands on the house's edge: its own square, or the one beside it, is inside
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(sq.getX() + dx, sq.getY() + dy, sq.getZ());
                if (room != null && room.getBuilding() == house) return true;
            }
        }
        return false;
    }

    /** The yard round the house at this spot, for her fight: "targets_in=x1:y1:x2:y2" (margin tiles out). */
    public static String yardRule(int x, int y, int z, int margin) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef b = room == null ? null : room.getBuilding();
        if (b == null) return "";
        return "targets_in=" + (b.getX() - margin) + ":" + (b.getY() - margin) + ":" + (b.getX() + b.getW() + margin) + ":"
            + (b.getY() + b.getH() + margin);
    }

    /** Outdoor squares close round the house at this spot (within margin tiles of its walls): "x,y;x,y". */
    public static String yardSpots(int x, int y, int z, int count, int margin) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef building = room == null ? null : room.getBuilding();
        if (building == null) return "";
        StringBuilder out = new StringBuilder();
        int found = 0;
        for (int tries = 0; tries < count * 40 && found < count; tries++) {
            int sx = building.getX() - margin + (int) (Math.random() * (building.getW() + 2 * margin));
            int sy = building.getY() - margin + (int) (Math.random() * (building.getH() + 2 * margin));
            IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(sx, sy, 0);
            if (sq == null || sq.getRoom() != null || !sq.isFree(false)) continue;
            out.append(sx).append(',').append(sy).append(';');
            found++;
        }
        return out.toString();
    }

    /** The herd thumps the doors while she is shut in: they are made whole again, so it never breaks in. */
    public static void mendDoors(int x, int y, int z) {
        for (IsoDoor door : outsideDoors(x, y, z)) {
            if (door.getHealth() < door.getMaxHealth()) door.setHealth(door.getMaxHealth());
            // shut too: the dead walked in through doors the map had left open (2026-11-28)
            if (door.IsOpen()) door.ToggleDoorSilent();
        }
    }

    private static List<IsoDoor> outsideDoors(int x, int y, int z) {
        List<IsoDoor> doors = new ArrayList<>();
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        if (room == null || room.getBuilding() == null) return doors;
        for (RoomDef r : room.getBuilding().getRooms()) {
            for (int sx = r.getX() - 1; sx <= r.getX2(); sx++) {
                for (int sy = r.getY() - 1; sy <= r.getY2(); sy++) {
                    IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(sx, sy, r.getZ());
                    if (sq == null) continue;
                    for (int i = 0; i < sq.getObjects().size(); i++) {
                        if (sq.getObjects().get(i) instanceof IsoDoor door && door.isExterior() && !doors.contains(door)) doors.add(door);
                    }
                }
            }
        }
        return doors;
    }

    /**
     * Every building on the map, one line each, for choosing her houses offline (2026-11-28): x,y,w,h,
     * the rooms as name@z:area separated by '|', alarmed, visited. Written to ~/Zomboid/llmnpc_buildings.csv.
     */
    public static int dumpBuildings() {
        java.io.File out = new java.io.File(System.getProperty("user.home"), "Zomboid/llmnpc_buildings.csv");
        int n = 0;
        try (java.io.PrintWriter w = new java.io.PrintWriter(out, java.nio.charset.StandardCharsets.UTF_8)) {
            w.println("x,y,w,h,rooms,alarmed,visited,explored");
            for (BuildingDef b : IsoWorld.instance.getMetaGrid().getBuildings()) {
                StringBuilder rooms = new StringBuilder();
                for (RoomDef r : b.getRooms()) {
                    if (rooms.length() > 0) rooms.append('|');
                    rooms.append(r.getName()).append('@').append(r.getZ()).append(':').append(r.getArea())
                        .append(':').append(r.getX()).append(':').append(r.getY()).append(':').append(r.getX2()).append(':').append(r.getY2());
                }
                w.println(b.getX() + "," + b.getY() + "," + b.getW() + "," + b.getH() + "," + rooms + "," + b.isAlarmed() + ","
                    + b.isHasBeenVisited() + "," + b.isAllExplored());
                n++;
            }
        } catch (java.io.IOException e) {
            System.out.println("[LLMNPC] site: building list failed: " + e);
        }
        return n;
    }

    /**
     * One house checked for her start, once loaded (2026-11-28): its doors and windows, the yard round it, water
     * close by, and whether the yard reaches a road on foot (a walled or fenced-in yard does not). One line.
     */
    public static String inspect(int x, int y, int z) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef b = room == null ? null : room.getBuilding();
        if (b == null) return "no building";
        zombie.iso.IsoCell cell = IsoWorld.instance.getCell();
        int doors = 0, doorsOpen = 0, doorsBroken = 0, doorsBarred = 0, windows = 0, windowsSmashed = 0, windowsBarred = 0, frames = 0;
        java.util.Set<IsoObject> seen = new java.util.HashSet<>();
        for (int sx = b.getX() - 1; sx <= b.getX() + b.getW(); sx++) {
            for (int sy = b.getY() - 1; sy <= b.getY() + b.getH(); sy++) {
                for (int sz = 0; sz <= 1; sz++) {
                    IsoGridSquare sq = cell.getGridSquare(sx, sy, sz);
                    if (sq == null) continue;
                    for (int i = 0; i < sq.getObjects().size(); i++) {
                        IsoObject o = sq.getObjects().get(i);
                        if (!seen.add(o)) continue;
                        if (o instanceof IsoDoor d && d.isExterior()) {
                            doors++;
                            if (d.IsOpen()) doorsOpen++;
                            if (d.isDestroyed()) doorsBroken++;
                            if (d.isBarricaded()) doorsBarred++;
                        } else if (o instanceof zombie.iso.objects.IsoWindow w) {
                            windows++;
                            if (w.isSmashed() || w.isDestroyed()) windowsSmashed++;
                            if (w.isBarricaded()) windowsBarred++;
                        } else if (o instanceof zombie.iso.objects.IsoWindowFrame) {
                            frames++;
                        }
                    }
                }
            }
        }
        // the yard: outdoor squares a few tiles round the walls, walked over from the outside door squares
        java.util.ArrayDeque<IsoGridSquare> open = new java.util.ArrayDeque<>();
        java.util.Set<IsoGridSquare> reached = new java.util.HashSet<>();
        for (IsoDoor d : outsideDoors(x, y, z)) {
            IsoGridSquare a = d.getSquare();
            IsoGridSquare o = IsoWorld.instance.getCell().getGridSquare(a.getX() - (d.getNorth() ? 0 : 1), a.getY() - (d.getNorth() ? 1 : 0), a.getZ());
            for (IsoGridSquare s : new IsoGridSquare[] {a, o}) {
                if (s != null && s.getRoom() == null && reached.add(s)) open.add(s);
            }
        }
        int road = 0, water = 0, yard = 0;
        int[][] steps = {{1, 0}, {-1, 0}, {0, 1}, {0, -1}};
        while (!open.isEmpty() && reached.size() < 6000) {
            IsoGridSquare s = open.poll();
            if (Math.abs(s.getX() - (b.getX() + b.getW() / 2)) > b.getW() / 2 + 40 || Math.abs(s.getY() - (b.getY() + b.getH() / 2)) > b.getH() / 2 + 40) continue;
            IsoObject floor = s.getFloor();
            String name = floor == null || floor.getSprite() == null || floor.getSprite().getName() == null ? "" : floor.getSprite().getName();
            if (name.contains("street")) road++;
            if (s.getX() >= b.getX() - 3 && s.getX() < b.getX() + b.getW() + 3 && s.getY() >= b.getY() - 3 && s.getY() < b.getY() + b.getH() + 3 && s.isFree(false)) yard++;
            for (int[] st : steps) {
                IsoGridSquare n = cell.getGridSquare(s.getX() + st[0], s.getY() + st[1], 0);
                if (n == null || reached.contains(n) || n.getRoom() != null || n.isWaterSquare() || !n.isSolidFloor() || s.isBlockedTo(n)) {
                    if (n != null && n.isWaterSquare()) water++;
                    continue;
                }
                reached.add(n);
                open.add(n);
            }
        }
        return "doors=" + doors + " open=" + doorsOpen + " broken=" + doorsBroken + " barred=" + doorsBarred + " windows=" + windows
            + " smashed=" + windowsSmashed + " wbarred=" + windowsBarred + " frames=" + frames + " yard=" + yard + " walk=" + reached.size()
            + " road=" + road + " water=" + water + " alarmed=" + b.isAlarmed() + " visited=" + b.isHasBeenVisited()
            + " spot=" + freeSpot(x, y, z);
    }

    /** True when both spots are inside the same building (the map's rooms; square.getBuilding() is often null). */
    public static boolean sameBuilding(double x1, double y1, double z1, double x2, double y2, double z2) {
        RoomDef a = IsoWorld.instance.getMetaGrid().getRoomAt((int) x1, (int) y1, (int) z1);
        RoomDef b = IsoWorld.instance.getMetaGrid().getRoomAt((int) x2, (int) y2, (int) z2);
        return a != null && b != null && a.getBuilding() != null && a.getBuilding() == b.getBuilding();
    }

    /** True once every square of the building at this spot, and a tile round it, is loaded. */
    public static boolean buildingLoaded(int x, int y, int z) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef building = room == null ? null : room.getBuilding();
        if (building == null) return IsoWorld.instance.getCell().getGridSquare(x, y, z) != null;
        for (int sx = building.getX() - 1; sx <= building.getX() + building.getW(); sx++) {
            for (int sy = building.getY() - 1; sy <= building.getY() + building.getH(); sy++) {
                if (IsoWorld.instance.getCell().getGridSquare(sx, sy, 0) == null) return false;
            }
        }
        return true;
    }

    /** Outdoor squares a few tiles round the building at this spot, for the zombies about it: "x,y;x,y". */
    public static String outsideSpots(int x, int y, int z, int count) {
        RoomDef room = IsoWorld.instance.getMetaGrid().getRoomAt(x, y, z);
        BuildingDef building = room == null ? null : room.getBuilding();
        if (building == null) return "";
        StringBuilder out = new StringBuilder();
        int found = 0;
        for (int tries = 0; tries < count * 20 && found < count; tries++) {
            int sx = building.getX() - 6 + (int) (Math.random() * (building.getW() + 12));
            int sy = building.getY() - 6 + (int) (Math.random() * (building.getH() + 12));
            IsoGridSquare sq = IsoWorld.instance.getCell().getGridSquare(sx, sy, 0);
            if (sq == null || sq.getRoom() != null || !sq.isFree(false)) continue;
            out.append(sx).append(',').append(sy).append(';');
            found++;
        }
        return out.toString();
    }
}
