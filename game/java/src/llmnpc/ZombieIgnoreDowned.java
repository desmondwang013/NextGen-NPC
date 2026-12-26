package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Down or gone, zombies do not notice her (2026-11-25). NpcDowned marked her invisible, but the
 * engine keeps cheat flags only in debug mode or multiplayer, so in a normal game zombies still spotted
 * her and came on. Every way a zombie takes a new target goes through IsoZombie.spotted: for her, while
 * down, it is skipped. NpcDowned still clears targets a zombie already had.
 */
@Patch(className = "zombie.characters.IsoZombie", methodName = "spotted")
public class ZombieIgnoreDowned {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.Argument(0) Object other) {
        return NpcBody.hiddenFromZombies(other);
    }
}
