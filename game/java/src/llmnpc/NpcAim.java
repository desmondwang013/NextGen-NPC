package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.physics.BallisticsController;

/**
 * A gun's aiming point comes from the mouse reticle of the shooter's player slot. She
 * shares the user's slot, so her shots would partly aim at the user's cursor. After the
 * engine updates her ballistics, her aiming point is moved to the zombie she is shooting.
 *
 * This code is copied into BallisticsController itself, so it may only call public
 * methods: the work is in NpcBody.aimBallistics, which never throws.
 */
@Patch(className = "zombie.core.physics.BallisticsController", methodName = "update")
public class NpcAim {
    @Patch.OnExit
    public static void exit(@Patch.This BallisticsController controller) {
        NpcBody.aimBallistics(controller);
    }
}
