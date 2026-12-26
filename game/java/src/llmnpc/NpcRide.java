package llmnpc;

import org.joml.Vector3f;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.vehicles.BaseVehicle;
import zombie.vehicles.VehiclePart;

/**
 * Riding along (2026-11-16: first of the individual modules). Following the player, when he gets
 * into a vehicle she takes a free passenger seat: walks to its door, climbs in with the game's own
 * enter animation, rides (the vehicle carries its passengers), and climbs out the same way when he gets
 * out and the vehicle has stopped. The steps are vanilla's ISEnterVehicle / ISExitVehicle, done by her
 * body: her own timed-action queue does not run.
 */
final class NpcRide {
    enum Phase { NONE, WALKING, ENTERING, SEATED, EXITING }

    static final float JOIN_TILES = 25f;           // he is in a vehicle this close: she comes along
    static final float DOOR_REACH = 1.6f;          // vanilla enters within 2 tiles of the seat's outside spot
    static final float WALK_MOST_SECONDS = 20f;    // on the way to the door this long without getting closer: give up
    static final float ANIM_MOST_SECONDS = 4f;

    private final NpcBody her;
    Phase phase = Phase.NONE;
    private BaseVehicle vehicle;
    private int seat = -1;
    private float seconds;
    private float bestGap;                         // walking: the closest she has been to the door so far
    private boolean walking;
    private String why = "";                       // last reason she could not get in, for her brain
    boolean stay;                                  // told to get in (get_in) or to wait while seated: she stays in
    private boolean ordered;                       // this boarding is her own order, not following him
    static final float RESEAT_MOST_SECONDS = 15f;  // after a load: how long to look for the vehicle she sat in
    private float reseatSeconds = -1;

    NpcRide(NpcBody her) {
        this.her = her;
    }

    boolean active() {
        return phase != Phase.NONE;
    }

    boolean seated() {
        return phase == Phase.SEATED || phase == Phase.EXITING || phase == Phase.ENTERING;
    }

    /** none, walking (to a seat), entering, seated (gets out when he does), waiting (seated, stays), exiting. */
    String state() {
        if (phase == Phase.SEATED && stay) return "waiting";
        return phase.name().toLowerCase();
    }

    String takeWhy() {
        String w = why;
        why = "";
        return w;
    }

    BaseVehicle vehicle() {
        return phase == Phase.NONE ? null : vehicle;
    }

    /** Following him: he got into a vehicle near her, so she takes a seat in it too. */
    boolean maybeJoin(IsoGameCharacter leader) {
        if (phase != Phase.NONE || leader == null || her.getVehicle() != null) return false;
        BaseVehicle his = leader.getVehicle();
        if (his == null || her.DistTo(leader) > JOIN_TILES) return false;
        return board(his);
    }

    /** Following him: walk to a free passenger seat of this vehicle and get in; false when there is none
     * she can use (why says: no_seat, or locked when the free seats are all behind locked doors). */
    boolean board(BaseVehicle v) {
        return board(v, false);
    }

    /** Her own order (get_in): board it and stay in until told otherwise. */
    boolean boardOrdered(BaseVehicle v) {
        if (phase == Phase.SEATED && vehicle == v) {
            stay = true;              // already in it: she just stays
            ordered = true;
            return true;
        }
        return board(v, true);
    }

    private boolean board(BaseVehicle v, boolean order) {
        int free = freeSeat(v);
        if (free < 0) {
            String reason = free == LOCKED ? "locked" : "no_seat";
            if (!why.equals(reason) || order) System.out.println("[LLMNPC] ride: " + (free == LOCKED
                ? "the free seats are behind locked doors" : "no free seat"));
            why = reason;
            return false;
        }
        why = "";
        vehicle = v;
        seat = free;
        phase = Phase.WALKING;
        seconds = 0;
        bestGap = Float.MAX_VALUE;
        walking = false;
        ordered = order;
        stay = order;
        System.out.println("[LLMNPC] ride: to seat " + seat + (order ? " (told to)" : ""));
        return true;
    }

    static final int LOCKED = -2;

    /** Front passenger first; a seat that is fitted, empty, and not behind a locked door. -1 when no
     * seat is free, LOCKED when the free ones are all behind locked doors. */
    static int freeSeat(BaseVehicle v) {
        boolean lockedOut = false;
        for (int s = 1; s < v.getMaxPassengers(); s++) {
            if (!v.isSeatInstalled(s) || v.isSeatOccupied(s)) continue;
            VehiclePart door = v.getPassengerDoor(s);
            if (door != null && door.getDoor() != null && door.getDoor().isLocked()) {
                lockedOut = true;
                continue;
            }
            return s;
        }
        return lockedOut ? LOCKED : -1;
    }

    /** A new order came. A walk to a seat stops (an ordered boarding is started again by its caller);
     * seated she stays seated, and an order that needs her feet gets her out (NpcBody, leave). */
    void cancelBoarding() {
        if (phase == Phase.WALKING) {
            stopWalk();
            reset("boarding called off");
        }
        stay = false;
        ordered = false;
    }

    /** Waiting while seated ("wait" in the car): she stays in it whatever he does. */
    void stayIn() {
        if (phase == Phase.SEATED || phase == Phase.ENTERING) stay = true;
    }

    /** Out for an order that needs her on foot, or told to get out: as soon as the vehicle stops. */
    void leave() {
        stay = false;
        if (phase == Phase.SEATED) startExit();
    }

    /** After a load: the game's own saved seat (IsoPlayer save: savedVehicleX/Y/Seat), looked for over
     * a few seconds while the vehicles load. */
    void reseatAfterLoad() {
        if (her.savedVehicleSeat >= 0) reseatSeconds = 0;
    }

    boolean reseating() {
        return reseatSeconds >= 0;
    }

    /** Every frame until the saved seat is taken again or given up; true when she was seated. */
    boolean steerReseat() {
        if (reseatSeconds < 0 || phase != Phase.NONE) return false;
        reseatSeconds += her.careFrameSeconds();
        int wanted = her.savedVehicleSeat;
        BaseVehicle found = null;
        for (BaseVehicle v : her.getCell().getVehicles()) {
            float dx = v.getX() - her.savedVehicleX, dy = v.getY() - her.savedVehicleY;
            // and where she was put on loading (a new game's Amy with an old seat on file was pulled 100 tiles off)
            float hx = v.getX() - her.getX(), hy = v.getY() - her.getY();
            if (dx * dx + dy * dy < 0.25f && hx * hx + hy * hy < 16f) {
                found = v;
                break;
            }
        }
        if (found == null || wanted < 0) {
            if (reseatSeconds > RESEAT_MOST_SECONDS || wanted < 0) {
                System.out.println("[LLMNPC] ride: the vehicle she sat in was not found after the load");
                endReseat();
            }
            return false;
        }
        var position = found.getPassengerPosition(wanted, "inside");
        if (position == null || found.isSeatOccupied(wanted) || !found.enter(wanted, her, position.getOffset())) {
            System.out.println("[LLMNPC] ride: her saved seat " + wanted + " is taken; she stays out");
            endReseat();
            return false;
        }
        her.savedVehicleSeat = -1;
        reseatSeconds = -1;
        vehicle = found;
        seat = wanted;
        found.setCharacterPosition(her, wanted, "inside");
        found.playPassengerAnim(wanted, "idle");
        phase = Phase.SEATED;
        stay = true;              // she was sitting there when the game was saved: she waits in it
        ordered = true;
        System.out.println("[LLMNPC] ride: seated again after the load (seat " + wanted + ")");
        return true;
    }

    private void endReseat() {
        her.savedVehicleSeat = -1;
        reseatSeconds = -1;
        her.outOfVehicleAfterLoad();
    }

    private Vector3f outside() {
        var position = vehicle.getPassengerPosition(seat, "outside");
        if (position == null) return null;
        return vehicle.getWorldPos(position.getOffset(), new Vector3f());
    }

    /** Every frame while boarding, riding or getting out; true when it has her body this frame. */
    boolean steer(IsoGameCharacter leader) {
        if (phase == Phase.NONE) return false;
        float dt = her.careFrameSeconds();
        seconds += dt;
        if (vehicle == null || vehicle.isRemovedFromWorld()) {
            reset("vehicle gone");
            return false;
        }
        switch (phase) {
            case WALKING -> {
                if (!ordered && leader != null && leader.getVehicle() != vehicle) {
                    stopWalk();
                    reset("he got out before she was in");
                    return false;
                }
                if (vehicle.isSeatOccupied(seat)) {
                    int other = freeSeat(vehicle);     // someone took it on the way: another, if one is free
                    if (other >= 0) {
                        stopWalk();
                        seat = other;
                        return true;
                    }
                }
                Vector3f spot = outside();
                if (spot != null) {
                    float gap = (float) Math.hypot(spot.x() - her.getX(), spot.y() - her.getY());
                    if (gap < bestGap - 0.5f) {
                        bestGap = gap;
                        seconds = 0;           // getting closer: a long walk is no reason to give up
                    }
                }
                if (spot == null || vehicle.isSeatOccupied(seat) || seconds > WALK_MOST_SECONDS) {
                    stopWalk();
                    why = "could_not_reach";
                    reset("could not get to the door");
                    return false;
                }
                if (Math.hypot(spot.x() - her.getX(), spot.y() - her.getY()) > DOOR_REACH) {
                    if (!walking || !her.careWalking()) {
                        walking = true;
                        her.careWalkTo(spot.x(), spot.y(), her.getZ(), "boarding");
                    }
                    return true;
                }
                stopWalk();
                if (!vehicle.enter(seat, her)) {
                    why = "could_not_reach";
                    reset("the game would not let her in");
                    return false;
                }
                her.setVariable("bEnteringVehicle", "true");
                vehicle.playPassengerSound(seat, "enter");
                phase = Phase.ENTERING;
                seconds = 0;
                return true;
            }
            case ENTERING -> {
                vehicle.playPassengerAnim(seat, "enter");
                if ("true".equals(her.getVariableString("EnterAnimationFinished")) || seconds > ANIM_MOST_SECONDS) {
                    her.clearVariable("EnterAnimationFinished");
                    her.clearVariable("bEnteringVehicle");
                    vehicle.setCharacterPosition(her, seat, "inside");
                    vehicle.playPassengerAnim(seat, "idle");
                    phase = Phase.SEATED;
                    seconds = 0;
                    System.out.println("[LLMNPC] ride: seated");
                }
                return true;
            }
            case SEATED -> {
                if (her.getVehicle() != vehicle) {
                    reset("no longer in the vehicle");
                    return false;
                }
                boolean heLeft = leader != null && leader.getVehicle() != vehicle;
                if (heLeft && !stay && vehicle.isStopped()) startExit();
                return true;
            }
            case EXITING -> {
                vehicle.playPassengerAnim(seat, "exit");
                if ("true".equals(her.getVariableString("ExitAnimationFinished")) || seconds > ANIM_MOST_SECONDS) {
                    her.clearVariable("ExitAnimationFinished");
                    her.clearVariable("bExitingVehicle");
                    BaseVehicle v = vehicle;
                    int s = seat;
                    v.exit(her);
                    v.setCharacterPosition(her, s, "outside");
                    v.updateHasExtendOffsetForExitEnd(her);
                    reset("out");
                    her.gotOutOfVehicle();
                    return false;
                }
                return true;
            }
            default -> {
                return false;
            }
        }
    }

    /** Out when the vehicle has stopped (vanilla lets nobody out of a moving one). */
    void startExit() {
        if (phase != Phase.SEATED || !vehicle.isStopped()) return;
        her.setVariable("bExitingVehicle", "true");
        vehicle.playPassengerSound(seat, "exit");
        phase = Phase.EXITING;
        seconds = 0;
        System.out.println("[LLMNPC] ride: getting out");
    }

    private void stopWalk() {
        if (walking && her.careWalking()) her.careStopPath("boarding");
        walking = false;
    }

    private void reset(String how) {
        if (phase != Phase.NONE) System.out.println("[LLMNPC] ride: " + how);
        phase = Phase.NONE;
        vehicle = null;
        seat = -1;
        walking = false;
        stay = false;
        ordered = false;
    }

    /** Tests only: board the player's vehicle, or the nearest one, now. */
    boolean boardNearestForTests(IsoPlayer player) {
        BaseVehicle best = player != null ? player.getVehicle() : null;
        if (best == null) {
            float bestGap = Float.MAX_VALUE;
            for (BaseVehicle v : her.getCell().getVehicles()) {
                float gap = her.DistTo(v);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = v;
                }
            }
        }
        return best != null && board(best);
    }
}
