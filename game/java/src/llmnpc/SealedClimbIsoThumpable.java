package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Her house while she is shut in at the start (2026-11-28): no zombie climbs in through its windows, broken or
 * not (two walked in through windows the map had left smashed). Skipped, the check answers false.
 */
@Patch(className = "zombie.iso.objects.IsoThumpable", methodName = "canClimbThrough")
public class SealedClimbIsoThumpable {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object climber) {
        try {
            return NpcSite.sealedAgainst(self, climber);
        } catch (RuntimeException exc) {
            return false;
        }
    }
}
