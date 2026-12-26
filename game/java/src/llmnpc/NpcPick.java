package llmnpc;

import me.zed_0xff.zombie_buddy.Exposer;
import zombie.iso.IsoObject;
import zombie.iso.IsoObjectPicker;

/**
 * What is drawn under a point of the screen, as the game's own right-click takes it: the picker's answer holds
 * the object in a class Lua cannot read, so the point key (LLMNPC_Bridge, markAtMouse) asks here.
 */
@Exposer.LuaClass
public final class NpcPick {
    private NpcPick() {}

    /** The object under this screen point (a door, a crate, a tree, the floor), or null over nothing. */
    public static IsoObject under(int x, int y) {
        IsoObjectPicker.ClickObject hit = IsoObjectPicker.Instance.ContextPick(x, y);
        return hit == null ? null : hit.tile;
    }
}
