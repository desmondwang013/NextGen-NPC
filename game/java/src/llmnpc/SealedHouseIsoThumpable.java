package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Her house while she is shut in at the start (2026-11-28): the dead's thumps on its doors, windows and
 * barricades do nothing, however long the player takes to come; once she opens the door it is a house again.
 */
@Patch(className = "zombie.iso.objects.IsoThumpable", methodName = "Thump")
public class SealedHouseIsoThumpable {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object self, @Patch.Argument(0) Object thumper) {
        try {
            return NpcSite.sealedAgainst(self, thumper);
        } catch (RuntimeException exc) {
            return false;
        }
    }
}
