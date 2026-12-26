package llmnpc;

import java.lang.reflect.Method;
import me.zed_0xff.zombie_buddy.Patch;
import zombie.characters.IsoPlayer;

/**
 * Her flashlight gives light (2026-12-21: "then players would not see each other's flashlights"). The game
 * does draw other players' flashlights: each lighting check it collects the lit items of the players at this
 * computer and of the players on the network (LightingJNI.checkPlayerTorches), and she is neither, so hers stayed
 * dark. Right after the game has done the first player at this computer, the same routine is run for each of our
 * characters, in a slot of its own far above the ones players use (the game keeps 1024 player slots of 4 lights).
 */
@Patch(className = "zombie.iso.LightingJNI", methodName = "checkPlayerTorches")
public class NpcTorch {
    static final int FIRST_SLOT = 1000;
    private static Method check, clear;
    private static volatile boolean broken, inside;

    /** Only this call is copied into the game's class, so nothing private of ours is named there (a private
     *  field named in the copied code stopped the game at load, 2026-12-21). */
    @Patch.OnExit
    public static void exit(@Patch.Argument(1) int slot) {
        NpcTorch.after(slot);
    }

    public static void after(int slot) {
        if (slot != 0 || inside || broken) return;
        inside = true;
        try {
            if (check == null) {
                Class<?> lighting = Class.forName("zombie.iso.LightingJNI");
                check = lighting.getDeclaredMethod("checkPlayerTorches", IsoPlayer.class, int.class);
                clear = lighting.getDeclaredMethod("clearPlayerTorches", int.class, int.class);
                check.setAccessible(true);
                clear.setAccessible(true);
            }
            int n = FIRST_SLOT;
            for (NpcBody body : NpcBody.present()) {
                int lit = body.showsLight() ? (Integer) check.invoke(null, body, n) : 0;
                clear.invoke(null, n, lit);
                n++;
            }
        } catch (Throwable exc) {
            broken = true;
            System.out.println("[LLMNPC] her flashlight cannot be drawn: " + exc + (exc.getCause() != null ? " / " + exc.getCause() : ""));
        } finally {
            inside = false;
        }
    }
}
