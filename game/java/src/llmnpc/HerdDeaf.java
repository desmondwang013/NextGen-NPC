package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Her herd at the start hears nothing (2026-11-28): alarms, shots and other noise used to pull them off her
 * house before the player came. Only the zombies NpcSite.leash marked; every other zombie hears as ever.
 */
@Patch(className = "zombie.characters.IsoZombie", methodName = "RespondToSound")
public class HerdDeaf {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object self) {
        try {
            return NpcSite.deaf(self);
        } catch (RuntimeException exc) {
            return false;
        }
    }
}
