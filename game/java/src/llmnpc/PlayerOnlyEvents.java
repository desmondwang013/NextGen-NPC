package llmnpc;

import me.zed_0xff.zombie_buddy.Patch;
import se.krka.kahlua.integration.LuaCaller;
import zombie.Lua.Event;

/**
 * The engine treats her as a player, so it announces player events for her to every mod.
 * Most cope; some keep per-player state for real players and break on her (Traits As
 * Skills errored on her gunshots). Every event still fires for her, vanilla and mod guns
 * included; only listeners from files on a short block list are skipped when she is a
 * participant. The work is in NpcBody.triggerForHer, which never throws.
 */
@Patch(className = "zombie.Lua.Event", methodName = "trigger")
public class PlayerOnlyEvents {
    @Patch.OnEnter(skipOn = true)
    public static boolean enter(@Patch.This Event event, @Patch.Argument(1) LuaCaller caller,
                                @Patch.Argument(2) Object[] params) {
        return NpcBody.triggerForHer(event, caller, params);
    }

    /** The one hook whose answer matters between her and the player: see NpcBody.passesBy. */
    @Patch.OnExit
    public static void exit(@Patch.This Event event, @Patch.Argument(2) Object[] params,
                            @Patch.Return(readOnly = false) boolean answer) {
        answer = answer || NpcBody.passesBy(event, params);
    }
}
