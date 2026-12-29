package llmnpc;

import zombie.characters.IsoPlayer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoDoor;
import zombie.iso.objects.IsoThumpable;

/**
 * Shutting the door behind her (2026-12-28). The pathfinder opens every door on her way and nothing ever shut one:
 * following him through a house she left a trail of open doors, and to block a doorway he had to walk past it, wait
 * for her to cross, and walk back to shut it himself. Now, a step or two past an open door she went through, she
 * reaches back and shuts it.
 *
 * Never on him: every player must be on her side of that door, clear of the doorway, in the room (or the outdoors)
 * she is in. Him still behind her, on another floor, or anywhere she cannot be sure of, and the door stays open.
 * Only while she goes with him, walks somewhere she was sent, or runs; never in a fight or while she works (a job
 * goes back and forth through the same doors). Garage doors stay as they are.
 */
final class NpcDoors {
    static final float CLOSE_FROM_TILES = 1.1f;     // her middle at least this far past the door's edge
    static final float CLOSE_WITHIN_TILES = 2.6f;   // and no farther: she reaches back for it
    static final float ALONG_MOST_TILES = 1.6f;     // and not off to the side of it
    static final float PLAYER_CLEAR_TILES = 2.0f;   // every player at least this far past it on her side
    static final float FORGET_SECONDS = 5.0f;

    private final NpcBody her;
    private IsoGridSquare last;
    private IsoObject door;        // the open door she just went through, or null
    private int doorX, doorY, doorZ;
    private boolean north;         // on the north edge of its square (across y), else the west edge (across x)
    private boolean herLow;        // she went to the low side (y < doorY when north, x < doorX when west)
    private float since;
    private String waitWhy = "";   // what last held her back from shutting it (for the log)

    NpcDoors(NpcBody her) {
        this.her = her;
    }

    /** Each frame on the game's thread. mayClose: she goes with him, walks where sent, or runs, and is free to. */
    void watch(boolean mayClose, float seconds) {
        IsoGridSquare now = her.getCurrentSquare();
        if (now == null) {
            last = null;
            door = null;
            return;
        }
        if (last != null && last != now && last.getZ() == now.getZ()) {
            IsoObject crossed = doorBetween(last, now);
            if (crossed != null && isOpen(crossed) && !isGarage(crossed)) {
                door = crossed;
                doorX = crossed.getSquare().getX();
                doorY = crossed.getSquare().getY();
                doorZ = crossed.getSquare().getZ();
                north = isNorth(crossed);
                herLow = north ? now.getY() < doorY : now.getX() < doorX;
                since = 0;
                waitWhy = "nothing yet";
            }
        }
        last = now;
        if (door == null) return;
        since += seconds;
        if (!mayClose || since > FORGET_SECONDS || !isOpen(door) || !stillThere()) {
            leave(!mayClose ? "busy (job, loot, fight, car or not following)" : since > FORGET_SECONDS ? "timed out: " + waitWhy
                : !isOpen(door) ? "already shut" : "door gone");
            return;
        }
        float past = pastEdge(her.getX(), her.getY());
        if (past < 0 || past > CLOSE_WITHIN_TILES || along(her.getX(), her.getY()) > ALONG_MOST_TILES || (int) her.getZ() != doorZ) {
            if (past > CLOSE_WITHIN_TILES) leave("she went on too far (" + String.format("%.1f", past) + " tiles past it): " + waitWhy);
            else if (past < -0.5f) leave("she went back through it");
            else waitWhy = "she was beside it, not past it";
            return;
        }
        if (past < CLOSE_FROM_TILES) {
            waitWhy = "she was still in the doorway";
            return;
        }
        if (!playersClear(now)) return;   // sets waitWhy
        if (doorwayTaken()) {
            waitWhy = "someone stood in the doorway";
            return;
        }
        try {
            if (door instanceof IsoDoor d) d.ToggleDoor(her);
            else if (door instanceof IsoThumpable t) t.ToggleDoor(her);
            System.out.println("[LLMNPC] doors: shut the door at " + doorX + "," + doorY + "," + doorZ + " behind her");
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] doors: could not shut the door at " + doorX + "," + doorY + "," + doorZ + ": " + exc);
        }
        door = null;
    }

    /** Diagnostics (2026-12-29: doors shut going in, never going out): why a door she went through stays open. */
    private void leave(String why) {
        System.out.println("[LLMNPC] doors: left open " + doorX + "," + doorY + "," + doorZ + ": " + why);
        door = null;
    }

    /** How far past the door's edge, on the side she went to (negative: on the side she came from). */
    private float pastEdge(float x, float y) {
        float gap = north ? y - doorY : x - doorX;
        return herLow ? -gap : gap;
    }

    private float along(float x, float y) {
        return north ? Math.abs(x - (doorX + 0.5f)) : Math.abs(y - (doorY + 0.5f));
    }

    /** Every player on her side of it, clear of the doorway, on its floor and in her room (or outdoors with her). */
    private boolean playersClear(IsoGridSquare mine) {
        boolean any = false;
        for (IsoPlayer p : IsoPlayer.players) {
            if (p == null || p == her || p.isDead()) continue;
            any = true;
            IsoGridSquare his = p.getCurrentSquare();
            if (his == null || his.getZ() != doorZ) {
                waitWhy = "the player was on another floor";
                return false;
            }
            float hisPast = pastEdge(p.getX(), p.getY());
            if (hisPast < PLAYER_CLEAR_TILES) {
                waitWhy = hisPast < 0 ? "the player was still on the other side" : "the player was in or near the doorway ("
                    + String.format("%.1f", hisPast) + " tiles past it)";
                return false;
            }
            if (his.getRoom() != mine.getRoom() || (his.getBuilding() == null) != (mine.getBuilding() == null)) {
                waitWhy = "the player was in another room";
                return false;
            }
        }
        if (!any) waitWhy = "no player found";
        return any;
    }

    /** Someone or something standing in the doorway (either square of it). */
    private boolean doorwayTaken() {
        IsoGridSquare sq = door.getSquare();
        IsoGridSquare other = her.getCell().getGridSquare(doorX - (north ? 0 : 1), doorY - (north ? 1 : 0), doorZ);
        return (sq != null && !sq.getMovingObjects().isEmpty()) || (other != null && !other.getMovingObjects().isEmpty());
    }

    private boolean stillThere() {
        IsoGridSquare sq = door.getSquare();
        return sq != null && sq.getX() == doorX && sq.getY() == doorY && sq.getZ() == doorZ && sq.getObjects().contains(door);
    }

    /** The door on the edge between two squares side by side, or null. A door sits on the north or west edge of the
     *  square with the higher y or x. */
    private static IsoObject doorBetween(IsoGridSquare a, IsoGridSquare b) {
        int dx = b.getX() - a.getX(), dy = b.getY() - a.getY();
        if (Math.abs(dx) + Math.abs(dy) != 1) return null;
        IsoGridSquare high = (dx > 0 || dy > 0) ? b : a;
        boolean wantNorth = dy != 0;
        var objects = high.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            IsoObject o = objects.get(i);
            if (isDoor(o) && isNorth(o) == wantNorth) return o;
        }
        return null;
    }

    private static boolean isDoor(IsoObject o) {
        return o instanceof IsoDoor || (o instanceof IsoThumpable t && t.isDoor());
    }

    private static boolean isNorth(IsoObject o) {
        if (o instanceof IsoDoor d) return d.getNorth();
        if (o instanceof IsoThumpable t) return t.getNorth();
        return false;
    }

    private static boolean isOpen(IsoObject o) {
        if (o instanceof IsoDoor d) return d.IsOpen() && !d.isDestroyed();
        if (o instanceof IsoThumpable t) return t.isDoor() && t.IsOpen();
        return false;
    }

    private static boolean isGarage(IsoObject o) {
        return o instanceof IsoDoor && IsoDoor.getGarageDoorIndex(o) != -1;
    }
}
