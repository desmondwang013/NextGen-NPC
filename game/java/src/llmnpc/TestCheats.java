package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * The engine allows cheats such as god mode only in debug mode or multiplayer.
 * Tests switch this on (NpcBody.protectForTests) so the player can be made
 * unharmed and unseen in a normal single-player game. Off by default.
 */
@Patch(className = "zombie.characters.PlayerCheats", methodName = "isCheatAllowed")
public class TestCheats {
    @Patch.OnExit
    public static void exit(@Patch.Return(readOnly = false) boolean allowed) {
        allowed = allowed || NpcBody.testCheats;
    }
}
