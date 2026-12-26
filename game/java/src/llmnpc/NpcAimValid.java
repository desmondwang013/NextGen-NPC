package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.core.physics.BallisticsController;

/**
 * Whether a shot can land on a character, the engine asks its physics: is the character on the line out of the
 * muzzle, or under the reticle as the camera sees it. Both are made for a hand on a mouse. Her muzzle stays level
 * when the target is on the ground below a roof, and the camera's line through her reticle found the zombie she
 * aimed at only about one shot in two (2026-12-16, with every shot set to hit). So the zombie in her sights counts
 * as under them. The engine's own wall check before this and its to-hit roll after it still decide the shot.
 *
 * This code is copied into BallisticsController itself, so it may only call public methods:
 * the work is in NpcBody.inHerSights, which never throws.
 */
@Patch(className = "zombie.core.physics.BallisticsController", methodName = "isValidTarget")
public class NpcAimValid {
    @Patch.OnExit
    public static void exit(@Patch.This BallisticsController controller, @Patch.Argument(0) int id,
                            @Patch.Return(readOnly = false) boolean valid) {
        valid = valid || NpcBody.inHerSights(controller, id);
    }
}
