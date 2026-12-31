package llmnpc;

import me.zed_0xff.zombie_buddy.Exposer;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.iso.IsoUtils;
import zombie.iso.PlayerCamera;

/**
 * A camera glance for story events (2026-12-09): the view eases over to a spot, holds a moment, and eases back
 * to the player, so he sees what the event is about (her trapped house at the start; her father's zombie). Uses the
 * camera's own pan offset (rightClickX/Y, which the view adds to its centre when it is drawn) after the camera's
 * update, so the game's camera is never fought and stops being touched the moment the glance ends. The player keeps
 * control throughout. From Lua: NpcCamera.glance(x, y, z, holdSeconds). Everything the hook touches is public: the
 * hook runs inside PlayerCamera (a package-private field crashed the game on its first frame, 2026-12-09).
 */
@Exposer.LuaClass
@Patch(className = "zombie.iso.PlayerCamera", methodName = "update")
public class NpcCamera {
    public static final double EASE_S = 1.2;      // to the spot, and back again
    public static volatile double tx, ty, tz;
    public static volatile long startMs = -1;
    public static volatile double holdS;
    public static volatile String last = "";   // debug(): what the last frame did
    public static volatile long calls;

    /** Eases the view to (x, y, z), holds it for holdSeconds, and eases back. A new glance replaces one under way. */
    public static void glance(double x, double y, double z, double holdSeconds) {
        if (danger()) {
            last = "skipped: zombies near the player";
            return;
        }
        tx = x;
        ty = y;
        tz = z;
        holdS = Math.max(0, holdSeconds);
        startMs = System.currentTimeMillis();
    }

    public static final float DANGER_TILES = 7f;

    /**
     * A zombie on its feet close to the player: the view stays on him (2026-12-31: the glance at her house came in
     * the middle of a fight at close quarters, and he was bitten while he could not see). Never throws.
     */
    public static boolean danger() {
        try {
            IsoPlayer p = IsoPlayer.players[0];
            if (p == null || p.getCell() == null) return false;
            var list = p.getCell().getZombieList();
            for (int i = 0; i < list.size(); i++) {
                IsoZombie z = list.get(i);
                if (z == null || z.isDead() || OtherNpcs.is(z) || Math.abs(z.getZ() - p.getZ()) > 0.75f) continue;
                if (p.DistTo(z) <= DANGER_TILES) return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** For tests: calls so far and what the last glance frame did. */
    public static String debug() {
        return "calls=" + calls + " " + last;
    }

    /** True while a glance is under way (a story can wait for it to end). */
    public static boolean busy() {
        return startMs >= 0;
    }

    public static double ease(double t) {   // smoothstep 0..1
        t = Math.max(0, Math.min(1, t));
        return t * t * (3 - 2 * t);
    }

    @Patch.OnExit
    public static void exit(@Patch.This PlayerCamera camera) {
        NpcCamera.apply(camera);
    }

    /** The glance's share of the pan, after the camera's own update; never throws. */
    public static void apply(PlayerCamera camera) {
        calls++;
        try {
            long start = startMs;
            if (start < 0 || camera.playerIndex != 0) return;
            IsoPlayer player = IsoPlayer.players[0];
            if (player == null) return;
            double s = (System.currentTimeMillis() - start) / 1000.0;
            if (s < EASE_S + holdS && calls % 10 == 0 && danger()) {
                // Zombies came close while he looked away: back to him at once, from where the view is now.
                double back = s < EASE_S ? EASE_S - s : 0;
                s = EASE_S + holdS + back;
                startMs = System.currentTimeMillis() - (long) (s * 1000);
            }
            double weight;
            if (s < EASE_S) weight = ease(s / EASE_S);
            else if (s < EASE_S + holdS) weight = 1;
            else if (s < 2 * EASE_S + holdS) weight = 1 - ease((s - EASE_S - holdS) / EASE_S);
            else {
                startMs = -1;
                return;
            }
            float px = player.getX(), py = player.getY(), pz = player.getZ();
            float dx = IsoUtils.XToScreen((float) tx, (float) ty, (float) tz, 0) - IsoUtils.XToScreen(px, py, pz, 0);
            float dy = IsoUtils.YToScreen((float) tx, (float) ty, (float) tz, 0) - IsoUtils.YToScreen(px, py, pz, 0);
            camera.rightClickX += (float) (dx * weight);
            camera.rightClickY += (float) (dy * weight);
            last = String.format("w=%.2f dx=%.0f dy=%.0f rc=%.0f,%.0f off=%.0f", weight, dx, dy, camera.rightClickX,
                camera.rightClickY, camera.getOffX());
        } catch (RuntimeException exc) {
            last = "error: " + exc;
            startMs = -1;   // never let a glance break the camera
        }
    }
}
