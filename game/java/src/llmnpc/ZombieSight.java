package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoZombie;

/**
 * A zombie's attack ends as soon as isTargetVisible is false, and the engine
 * answers from the target's player-index sight data. Hers is the user's, so
 * zombies attacking her would give up whenever the user could not see them.
 */
@Patch(className = "zombie.characters.IsoZombie", methodName = "isTargetVisible")
public class ZombieSight {
    @Patch.OnExit
    public static void exit(@Patch.This IsoZombie zombie, @Patch.Return(readOnly = false) boolean visible) {
        visible = NpcBody.zombieCanSeeTarget(zombie, visible);
    }
}
