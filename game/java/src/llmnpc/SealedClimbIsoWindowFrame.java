package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;

/**
 * Her house while she is shut in at the start (2026-11-28): no zombie climbs in through its windows, broken or
 * not (two walked in through windows the map had left smashed). Skipped, the check answers false.
 */
@Patch(className = "zombie.iso.objects.IsoWindowFrame", methodName = "canClimbThrough")
public class SealedClimbIsoWindowFrame {
    // The game (42.23) has two checks of this name: the frame's own, which only hands on to a shared one
    // (frame, climber). A hook that names "this" fits only the first, and the patcher then dropped both (the frames
    // of her house were not sealed; seen in the load log 2026-12-21). So: no "this", and the answer is given on the
    // shared one, where both arguments are there.
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.AllArguments Object[] args) {
        try {
            return args != null && args.length == 2 && NpcSite.sealedAgainst(args[0], args[1]);
        } catch (RuntimeException exc) {
            return false;
        }
    }
}
