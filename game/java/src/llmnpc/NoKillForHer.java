package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * She never dies (2026-11-14). IsoGameCharacter.Kill is final, so every overload gets this code:
 * for her it puts her health back above the floor and skips the original; for anyone else it does
 * nothing. The work is in NpcBody.refuseDeathFor, which never throws.
 */
@Patch(className = "zombie.characters.IsoGameCharacter", methodName = "Kill")
public class NoKillForHer {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object self) {
        return NpcBody.refuseDeathFor(self, "Kill");
    }
}
