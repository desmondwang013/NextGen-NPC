package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * isAnyAimKeyDown (a default method of CharacterInputComponentEntity, which IsoPlayer
 * inherits) reads the mouse and keys of the character's player slot. She shares the
 * user's, so the user holding right mouse read as her aiming too (her head look and aim
 * vector then followed the user's cursor). Her aim key is never down: her aiming is her
 * own code's vars.aiming. Skipping the original returns false.
 */
@Patch(className = "zombie.characters.CharacterInputComponentEntity", methodName = "isAnyAimKeyDown")
public class NpcAimKey {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object character) {
        return character instanceof NpcBody;
    }
}
