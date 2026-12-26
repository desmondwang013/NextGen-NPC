package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Skill XP is added through IsoGameCharacter.XP.AddXP. Its short forms, which vanilla and
 * mods use for nearly all XP, do nothing unless the character is a local player, and she is
 * not one, so she never levelled. For her, those forms are passed to the full form exactly
 * as they would be for a local player; for everyone else nothing changes.
 *
 * Every AddXP overload gets this code, so it takes all arguments; it is copied into the XP
 * class, so it may only call public methods: the work is in NpcBody.addXpForHer.
 */
@Patch(className = "zombie.characters.IsoGameCharacter$XP", methodName = "AddXP")
public class NpcXp {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Object xp, @Patch.AllArguments Object[] args) {
        return NpcBody.addXpForHer(xp, args);
    }
}
