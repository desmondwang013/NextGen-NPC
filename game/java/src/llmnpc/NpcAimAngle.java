package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;

/**
 * Every frame a character aims a gun, IsoGameCharacter.updateInternal turns a local player
 * to face the aiming cursor of its player slot (IsoPlayer.setAngleFromAim). She counts as
 * local and shares the user's slot, so while the user held right mouse she turned to the
 * user's crosshair, over the facing her own code set (the author found it by eye). For her it is
 * skipped: she faces the zombie she is shooting.
 */
@Patch(className = "zombie.characters.IsoPlayer", methodName = "setAngleFromAim")
public class NpcAimAngle {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This IsoPlayer player) {
        return player instanceof NpcBody;
    }
}
