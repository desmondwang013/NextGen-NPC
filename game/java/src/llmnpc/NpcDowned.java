package llmnpc;

import zombie.GameTime;
import zombie.ai.states.PlayerOnGroundState;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoDirections;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoMovingObject;
import zombie.iso.IsoObject;
import zombie.iso.SpriteDetails.IsoFlagType;

/**
 * Her worst case (2026-11-15): she never dies. At the health floor she drops unconscious and sits
 * slumped where she fell; zombies lose interest. The player treats her there: bandages her bleeding
 * wounds, then helps her up (the bridge's menu and timed actions). Up again she is weak: her health is
 * held at CAP_HEALTH and she limps until she has rested in a bed (NpcCare's bed rest); she asks for that
 * rest at home, or anywhere when there is no home. The first rescue of a save is worth a lot to her.
 * Left alone (the clock runs only while the player is more than NEAR_TILES away) for RESCUE_HOURS, she
 * is gone; HOME_AFTER_HOURS later she is home (the "home" place, else where she first joined), still
 * weak, and rests there by herself. Outcomes reach her brain and her affinity through the bridge.
 *
 * Carrying her to a bed was tried first and set aside for want of animations: see
 * docs/archive/downed_carry_standin.md (tag archive/downed-carry-standin).
 *
 * Timers are world-hour stamps, ticked by the bridge even when she is far and not updating.
 */
final class NpcDowned {
    enum Phase { UP, DOWN, GONE }

    static final double RESCUE_HOURS = 2.0;
    static final double HOME_AFTER_HOURS = 24.0;
    static final float NEAR_TILES = 20f;
    static final float CAP_HEALTH = 50f;
    static final float RISE_HEALTH = 30f;
    static final float FULL_HEALTH = 100f;

    private final NpcBody her;
    Phase phase = Phase.UP;
    private double downAt, lastNearAt, goneAt;
    private boolean capped;               // weak since she was down, until a rest in a bed
    private boolean restOnArrival;        // home by herself: she lies down to rest first thing
    private double homeX = Double.NaN, homeY, homeZ;
    private String outcome = "";          // "rescued" / "abandoned", taken once by the bridge
    private double lastSlumpAt = -1e9;
    // Her downed pose: vanilla animations played as an action (the mod's AnimSets/player/actions/LLMNPC_*):
    // a fall, then lying; helped up, the matching get-up. The slumped sit stays as the fallback.
    static String fallAction = "LLMNPC_FallDeath";
    static String lieAction = "LLMNPC_LieBack";
    static final double FALL_SECONDS = 2.2;
    static final double RISE_SECONDS = 2.6;
    private double poseSince;
    private String pose = "";
    private double risingUntil = -1;


    NpcDowned(NpcBody her) {
        this.her = her;
    }

    static double hours() {
        return GameTime.getInstance().getWorldAgeHours();
    }

    /** Down or gone: her steering stops (drive returns early). */
    boolean active() {
        return phase != Phase.UP;
    }

    String phaseName() {
        return phase.name().toLowerCase();
    }

    /**
     * Weak only while both hold: the cap is set (she was down and has not rested in a bed since) and her health
     * really is held at the cap or below (2026-11-20: down, cap applied, then check the cap exists and her
     * health is really locked at 50 before she counts as weak).
     */
    boolean capped() {
        if (!capped) return false;
        var body = her.getBodyDamage();
        return body == null || body.getHealth() <= CAP_HEALTH + 1f;
    }

    /** Health at the floor: she drops where she stands. */
    void knockOut(String why) {
        if (phase != Phase.UP) return;
        phase = Phase.DOWN;
        downAt = hours();
        lastNearAt = downAt;
        her.downCancelAll();
        startPose(fallAction);
        System.out.println("[LLMNPC] down: unconscious (" + why + ")");
    }

    /** Every frame she updates while down or gone. */
    void steer() {
        shakeOffZombies();
        clearInfection();
        if (phase == Phase.DOWN) {
            her.setInvisible(true);
            if (lieAction.isEmpty()) {
                her.setAsleep(true);
                if (!her.isSitOnGround() && hours() - lastSlumpAt > 2.0 / 3600) slump();   // a hit stood her up
            } else {
                if (pose.equals(fallAction) && seconds() - poseSince > FALL_SECONDS) startPose(lieAction);
                holdPose();
            }
        }
    }

    /** Helped up, the get-up animation plays out before she moves again. */
    boolean rising() {
        if (risingUntil < 0) return false;
        if (seconds() < risingUntil) {
            holdPose();
            return true;
        }
        risingUntil = -1;
        endPose();
        return false;
    }

    private static double seconds() {
        return System.nanoTime() / 1e9;
    }

    private void startPose(String action) {
        if (action.isEmpty()) {
            slump();
            return;
        }
        pose = action;
        poseSince = seconds();
        her.setSitOnGround(false);
        her.setAsleep(false);
        her.setVariable("PerformingAction", action);
        her.setVariable("IsPerformingAnAction", true);
        her.setHideWeaponModel(true);       // lying with a bat stuck up in her hand looked wrong
    }

    /** A hit reaction or anything else may clear it: set again. */
    private void holdPose() {
        if (pose.isEmpty()) return;
        if (!pose.equals(her.getVariableString("PerformingAction"))) her.setVariable("PerformingAction", pose);
        if (!her.getVariableBoolean("IsPerformingAnAction")) her.setVariable("IsPerformingAnAction", true);
    }

    private void endPose() {
        if (pose.isEmpty()) return;
        pose = "";
        her.clearVariable("PerformingAction");
        her.setVariable("IsPerformingAnAction", false);
        her.setHideWeaponModel(false);
    }

    /** Tests only: the lying (and fall) animation used from the next knock-out; "" for the slumped sit. */
    static void setPoseForTests(String fall, String lie) {
        fallAction = fall;
        lieAction = lie;
    }

    /** Tests only: switch the pose she lies in now. */
    void showPoseForTests(String action) {
        if (phase == Phase.DOWN) startPose(action);
    }

    /** Every frame she updates while up: the cap, and resting on arrival home. */
    void watchUp() {
        clearInfection();
        if (her.isCurrentState(PlayerOnGroundState.instance())) clearOfVehicle();
        if (!capped) return;
        var body = her.getBodyDamage();
        if (body != null && body.getHealth() > CAP_HEALTH) body.ReduceGeneralHealth(body.getHealth() - CAP_HEALTH);
        IsoGridSquare at = her.getCurrentSquare();
        boolean onGround = at != null && at.getX() == (int) Math.floor(her.getX()) && at.getY() == (int) Math.floor(her.getY());
        if (restOnArrival && onGround && !her.careBusy()) {
            restOnArrival = false;
            her.restInBed(true);
        }
    }

    private double sweptAt = -1e9;

    /** From the bridge every state write, near or far: the clocks. */
    void tick(IsoPlayer player) {
        double now = hours();
        if (player != null && now - sweptAt > 5.0 / 3600) {
            sweptAt = now;
            clearOldStandIns(player);
        }
        if (phase == Phase.DOWN) {
            boolean near = player != null && Math.hypot(player.getX() - her.getX(), player.getY() - her.getY()) <= NEAR_TILES;
            if (now - lastNearAt >= RESCUE_HOURS) {
                abandon(now);              // also when he comes back too late (she was not updating meanwhile)
            } else if (near) {
                lastNearAt = now;
            }
        } else if (phase == Phase.GONE && now - goneAt >= HOME_AFTER_HOURS) {
            comeHome();
        }
    }

    /** Stand-in bodies from the archived carry version (tagged llmnpcStandIn) saved into a world: removed. */
    private void clearOldStandIns(IsoPlayer player) {
        if (her.getCell() == null || player.getCurrentSquare() == null) return;
        int px = player.getCurrentSquare().getX(), py = player.getCurrentSquare().getY(), pz = player.getCurrentSquare().getZ();
        for (int dx = -10; dx <= 10; dx++) {
            for (int dy = -10; dy <= 10; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(px + dx, py + dy, pz);
                if (sq == null) continue;
                for (var body : new java.util.ArrayList<>(sq.getDeadBodys())) {
                    if (body.hasModData() && body.getModData().rawget("llmnpcStandIn") != null) {
                        sq.removeCorpse(body, false);
                        body.removeFromWorld();
                        System.out.println("[LLMNPC] down: removed an old stand-in body");
                    }
                }
            }
        }
    }

    private void slump() {
        her.setBed(null);
        her.setBedType("floor");
        her.setForceWakeUpTime(-1f);
        her.setAsleepTime(0f);
        her.setAsleep(true);
        her.reportEvent("EventSitOnGround");
        lastSlumpAt = hours();
    }

    private void shakeOffZombies() {
        var zombies = her.getCell().getZombieList();
        for (int i = 0; i < zombies.size(); i++) {
            IsoZombie z = zombies.get(i);
            if (z.getTarget() == her) z.setTarget(null);
            IsoMovingObject eating = z.getEatBodyTarget();
            if (eating == her) z.setEatBodyTarget(null, false);
        }
    }

    /** She is immune: bites wound her but never infect her. */
    void clearInfection() {
        var body = her.getBodyDamage();
        if (body == null || !body.IsInfected()) return;
        body.setInfected(false);
        body.setInfectionTime(-1f);
        for (var part : body.getBodyParts()) part.SetInfected(false);
    }

    private void hide(boolean hidden) {
        her.setInvisible(hidden);
        her.setGhostMode(hidden);
        her.setSceneCulled(hidden);
    }

    // ------------------------------------------------------------------ outcomes

    /** The player bandaged her and gave her a hand: she is up, weak, and limping. */
    boolean helpUp() {
        if (phase != Phase.DOWN) return false;
        var body = her.getBodyDamage();
        raise(body, RISE_HEALTH);
        her.setAsleep(false);
        her.setInvisible(false);
        if (pose.isEmpty()) {
            her.setSitOnGround(false);
            her.setVariable("forceGetUp", true);
        } else {
            startPose(lieAction.endsWith("Front") ? "LLMNPC_GetUpFront" : "LLMNPC_GetUpBack");
            risingUntil = seconds() + RISE_SECONDS;
        }
        phase = Phase.UP;
        capped = true;
        clearOfVehicle();
        outcome = "rescued";
        System.out.println("[LLMNPC] down: helped up");
        return true;
    }

    private void abandon(double now) {
        endPose();
        her.setAsleep(false);
        her.setSitOnGround(false);
        hide(true);
        phase = Phase.GONE;
        goneAt = now;
        System.out.println("[LLMNPC] down: left too long; she will find her way home");
    }

    /**
     * A day later she is home (the "home" place, else where she first joined), weak, and lies down to
     * rest. Only once home is loaded (the player near enough): put down where no ground was loaded, she
     * counted as falling the whole time, and landing took her down again (2026-11-15).
     */
    private void comeHome() {
        IsoGridSquare home = Double.isNaN(homeX) ? her.getCurrentSquare()
            : her.getCell().getGridSquare((int) Math.floor(homeX), (int) Math.floor(homeY), (int) Math.floor(homeZ));
        if (home == null) return;           // still on her way: she arrives when home is loaded
        putHerAt(home.getX() + 0.5f, home.getY() + 0.5f, home.getZ());
        her.setFallTime(0f);
        hide(false);
        var body = her.getBodyDamage();
        raise(body, RISE_HEALTH);
        phase = Phase.UP;
        capped = true;
        restOnArrival = true;
        outcome = "abandoned";
        System.out.println("[LLMNPC] down: home by herself");
    }

    /** A full rest in a bed (NpcCare): her strength is back. */
    void recovered() {
        if (!capped) return;
        capped = false;
        var body = her.getBodyDamage();
        raise(body, FULL_HEALTH);
        System.out.println("[LLMNPC] down: recovered after a rest in bed");
    }

    /** Her health up to at least this: her parts, and the overall value, which is kept on its own. */
    private static void raise(zombie.characters.BodyDamage.BodyDamage body, float to) {
        if (body == null || body.getHealth() >= to) return;
        // The game works the overall value out from her parts, and one push fell short: raised to 30 she stood at 16,
        // six above the floor (2026-12-20). Pushed and worked out again until it holds, all at once.
        for (int i = 0; i < 60 && body.getHealth() < to - 0.05f; i++) {
            body.AddGeneralHealth(to - body.getHealth());
            body.calculateOverallHealth();
        }
        if (body.getHealth() < to - 1f) body.setOverallBodyHealth(to);
    }

    /**
     * Lying on tiles a car covers, the game holds her on the ground: its "on ground" state leaves for "get up" only
     * when she is not under a vehicle, and beside a car she counts as under it. (2026-12-21: helped up next to a
     * car she stayed lying, talking and "following" from the floor.) She is shifted the shortest way out from under
     * it, never through a wall.
     */
    void clearOfVehicle() {
        if (!her.isUnderVehicle()) return;
        float x0 = her.getX(), y0 = her.getY(), z = her.getZ();
        IsoGridSquare from = her.getCell().getGridSquare((int) Math.floor(x0), (int) Math.floor(y0), (int) Math.floor(z));
        float bestX = 0, bestY = 0, best = Float.MAX_VALUE;
        for (int dir = 0; dir < 8; dir++) {
            double angle = dir * Math.PI / 4;
            float dx = (float) Math.cos(angle), dy = (float) Math.sin(angle);
            IsoGridSquare last = from;
            for (float step = 0.3f; step <= 4f && step < best; step += 0.3f) {
                float x = x0 + dx * step, y = y0 + dy * step;
                IsoGridSquare square = her.getCell().getGridSquare((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
                if (square == null || !square.isFree(false)) break;
                if (last != null && square != last && last.isBlockedTo(square)) break;
                last = square;
                putHerAt(x, y, z);
                if (!her.isUnderVehicle()) {
                    best = step;
                    bestX = x;
                    bestY = y;
                    break;
                }
            }
        }
        if (best == Float.MAX_VALUE) {
            putHerAt(x0, y0, z);
            return;
        }
        putHerAt(bestX, bestY, z);
        System.out.println(String.format("[LLMNPC] down: moved %.1f tiles out from under a vehicle", best));
    }

    private void putHerAt(float x, float y, float z) {
        her.setX(x);
        her.setY(y);
        her.setZ(z);
        her.setLastX(x);
        her.setLastY(y);
        her.setLastZ(z);
        IsoGridSquare square = her.getCell().getGridSquare((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        if (square != null) her.setCurrent(square);
    }

    void setHome(double x, double y, double z) {
        homeX = x;
        homeY = y;
        homeZ = z;
    }

    /** "rescued" or "abandoned" once, after she is up again; "" otherwise. */
    String takeOutcome() {
        String o = outcome;
        outcome = "";
        return o;
    }

    /** A real bed (the game also flags chairs, sofas and bathtubs as beds). */
    static boolean isRealBed(IsoObject o) {
        return o != null && o.getProperties() != null && o.getProperties().has(IsoFlagType.bed)
            && o.getSprite() != null && o.getSprite().getName() != null && o.getSprite().getName().contains("bedding");
    }

    /**
     * A real bed vanilla's get-on-bed can lie her on. It finds the bed's other half on one neighbour square
     * and indexes it without a check; a bed whose other half is not there threw every 8 s and she never lay
     * down (a bed in the test house living room, 2026-11-16). Same lookup as
     * ISWorldObjectContextMenu.onGetOnBed.
     */
    static boolean isLyingBed(IsoObject o) {
        if (!isRealBed(o) || o.getSquare() == null) return false;
        var sprite = o.getSprite();
        var grid = sprite.getSpriteGrid();
        if (grid == null) return false;
        String facing = zombie.seating.SeatingManager.getInstance().getFacingDirection(o);
        IsoDirections other = null;
        if ("N".equals(facing) && grid.getSpriteGridPosY(sprite) == 0) other = IsoDirections.S;
        else if ("S".equals(facing) && grid.getSpriteGridPosY(sprite) == 1) other = IsoDirections.N;
        else if ("W".equals(facing) && grid.getSpriteGridPosX(sprite) == 0) other = IsoDirections.E;
        else if ("E".equals(facing) && grid.getSpriteGridPosX(sprite) == 1) other = IsoDirections.W;
        if (other == null) return true;
        var square = o.getSquare().getAdjacentSquare(other);
        if (square == null) return false;
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            IsoObject obj = objects.get(i);
            if (obj.getSprite() != null && obj.getProperties() != null && obj.getProperties().has(IsoFlagType.bed)) return true;
        }
        return false;
    }

    // ------------------------------------------------------------------ save and load

    /** phase|downAt|lastNearAt|goneAt|capped|restOnArrival */
    String state() {
        if (phase == Phase.UP && !capped) return "";
        return String.join("|", phaseName(), f(downAt), f(lastNearAt), f(goneAt), capped ? "1" : "0", restOnArrival ? "1" : "0");
    }

    private static String f(double v) {
        return String.format(java.util.Locale.ROOT, "%.4f", v);
    }

    void restore(String text) {
        if (text == null || text.isEmpty()) return;
        String[] p = text.split("\\|");
        if (p.length != 6) return;          // a save from the archived carry version: nothing to restore
        try {
            phase = Phase.valueOf(p[0].toUpperCase());
            downAt = Double.parseDouble(p[1]);
            lastNearAt = Double.parseDouble(p[2]);
            goneAt = Double.parseDouble(p[3]);
            capped = p[4].equals("1");
            restOnArrival = p[5].equals("1");
            // Her body loads before this: a cap the saved body does not show (health above it) is stale, and
            // goes, rather than taking her health down to it.
            var body = her.getBodyDamage();
            if (capped && phase == Phase.UP && body != null && body.getHealth() > CAP_HEALTH + 1f) {
                System.out.println("[LLMNPC] down: saved as weak, but her health is " + Math.round(body.getHealth())
                    + ": the cap is dropped");
                capped = false;
                restOnArrival = false;
            }
            if (phase == Phase.DOWN) {
                her.downCancelAll();
                startPose(lieAction);
            } else if (phase == Phase.GONE) {
                her.downCancelAll();
                hide(true);
            }
            System.out.println("[LLMNPC] down: restored as " + phaseName() + (capped ? ", weak" : "")
                + (body != null ? ", health " + Math.round(body.getHealth()) : ""));
        } catch (RuntimeException exc) {
            phase = Phase.UP;
            System.out.println("[LLMNPC] down: could not restore '" + text + "': " + exc);
        }
    }

    // ------------------------------------------------------------------ tests

    /** Tests only: the clocks moved on by this many hours. */
    void shiftForTests(double h) {
        downAt -= h;
        lastNearAt -= h;
        goneAt -= h;
    }
}
