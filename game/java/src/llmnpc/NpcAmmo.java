package llmnpc;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import zombie.characters.IsoGameCharacter;
import zombie.entity.components.crafting.recipe.HandcraftLogic;
import zombie.entity.components.crafting.recipe.OutputMapper;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.inventory.types.HandWeapon;
import zombie.scripting.ScriptManager;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.entity.components.crafting.OutputScript;
import zombie.scripting.objects.Item;

/**
 * The rounds for a gun: which kinds fit it, and the boxes of them a character carries.
 *
 * The game gives a gun one kind of round. A gun mod may let it take several (soft point, hollow point, slugs) or
 * replace the game's rounds with its own while guns made before it keep their old kind: counting only the gun's own
 * kind, she stood with the right rounds in her bag and called the gun empty (2026-12-17). Which kinds fit is
 * asked of the mod's Lua (LLMNPC_Guns.lua: LLMNPC_RoundsFor), where a gun mod's own answer is plugged in.
 *
 * Boxes: a box of rounds is opened by the recipe the game runs on a double click, so what comes out and how many is
 * the game's (or the gun mod's) own.
 */
final class NpcAmmo {
    private NpcAmmo() {}

    /** The kinds of round (item types) that fit this gun; the kind it takes now comes first. */
    static List<String> fitting(HandWeapon gun) {
        List<String> kinds = new ArrayList<>();
        if (gun.getAmmoType() != null) kinds.add(gun.getAmmoType().getItemKey());
        try {
            Object fn = zombie.Lua.LuaManager.getFunctionObject("LLMNPC_RoundsFor");
            if (fn != null) {
                var ret = zombie.Lua.LuaManager.caller.protectedCall(zombie.Lua.LuaManager.thread, fn, gun);
                if (ret.isSuccess() && !ret.isEmpty() && ret.getFirst() instanceof String more) {
                    for (String kind : more.split(";")) {
                        if (!kind.isBlank() && !kinds.contains(kind.trim())) kinds.add(kind.trim());
                    }
                }
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] rounds: asking which fit failed: " + exc);
        }
        return kinds;
    }

    /** Loose rounds of these kinds in a bag (and the bags in it). */
    static int loose(ItemContainer inventory, List<String> kinds) {
        int n = 0;
        for (String kind : kinds) n += inventory.getCountTypeRecurse(kind);
        return n;
    }

    /** The first of these kinds she has loose, or null. */
    static String carried(ItemContainer inventory, List<String> kinds) {
        for (String kind : kinds) if (inventory.getCountTypeRecurse(kind) > 0) return kind;
        return null;
    }

    /**
     * A box she carries that opens into one of these kinds, or a carton of such boxes when she has no box; null
     * when she has neither.
     */
    static InventoryItem box(IsoGameCharacter her, List<String> kinds) {
        InventoryItem carton = null;
        for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
            String gives = opensInto(item.getScriptItem());
            if (gives == null) continue;
            if (kinds.contains(gives)) return item;
            Item inner = ScriptManager.instance.getItem(gives);
            if (carton == null && inner != null && kinds.contains(String.valueOf(opensInto(inner)))) carton = item;
        }
        return carton;
    }

    /** Opens the box as the game does on a double click; what came out goes into her bag. How many things came out. */
    static int open(IsoGameCharacter her, InventoryItem box) {
        CraftRecipe recipe = recipeOf(box.getScriptItem());
        if (recipe == null) return 0;
        try {
            HandcraftLogic logic = new HandcraftLogic(her, null, null);
            ArrayList<ItemContainer> containers = new ArrayList<>();
            containers.add(her.getInventory());
            for (InventoryItem item : her.getInventory().getItems()) {
                if (item instanceof zombie.inventory.types.InventoryContainer bag && bag.getInventory() != null) containers.add(bag.getInventory());
            }
            logic.setContainers(containers);
            logic.setRecipeFromContextClick(recipe, box);     // this box, not whichever box of the recipe comes first
            if (!logic.canPerformCurrentRecipe() || !logic.performCurrentRecipe()) return 0;
            ArrayList<InventoryItem> out = new ArrayList<>();
            logic.getCreatedOutputItems(out);
            for (InventoryItem item : out) her.getInventory().AddItem(item);
            logic.getRecipeData().luaCallOnCreate(her);
            logic.getRecipeData().processDestroyAndUsedItems(her);
            System.out.println("[LLMNPC] rounds: opened " + box.getFullType() + " -> " + out.size()
                + (out.isEmpty() ? "" : " " + out.get(0).getFullType()));
            return out.size();
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] rounds: opening " + box.getFullType() + " failed: " + exc);
            return 0;
        }
    }

    /**
     * She loaded so many of this kind into the gun, which held so many before: a gun mod that keeps what a gun
     * holds (its damage with it) is told.
     */
    static void loaded(HandWeapon gun, String kind, int count, int before) {
        try {
            Object fn = zombie.Lua.LuaManager.getFunctionObject("LLMNPC_RoundLoaded");
            if (fn != null) {
                zombie.Lua.LuaManager.caller.protectedCall(zombie.Lua.LuaManager.thread, fn, gun, kind, (double) count, (double) before);
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] rounds: telling the gun mod failed: " + exc);
        }
    }

    /**
     * She finished working a gun's action (a rack, or one cut short). A gun mod that keeps the state of the action
     * itself is told (LLMNPC_Guns.lua: LLMNPC_GunRacked): Gunworks held her pump shotgun's bolt open after her
     * first rack, and every pull of the trigger after it was a dry one (reported 2026-12-27).
     */
    static void racked(HandWeapon gun) {
        if (gun == null) return;
        try {
            Object fn = zombie.Lua.LuaManager.getFunctionObject("LLMNPC_GunRacked");
            if (fn != null) {
                zombie.Lua.LuaManager.caller.protectedCall(zombie.Lua.LuaManager.thread, fn, gun);
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] rounds: telling the gun mod of a rack failed: " + exc);
        }
    }

    private static final Map<String, String> OPENS = new HashMap<>();   // item type -> what its box recipe gives ("" for none)

    /** What opening this thing gives (an item type), when the game opens it with a one-thing-in recipe; else null. */
    private static String opensInto(Item script) {
        if (script == null) return null;
        String known = OPENS.get(script.getFullName());
        if (known != null) return known.isEmpty() ? null : known;
        String gives = "";
        try {
            CraftRecipe recipe = recipeOf(script);
            if (recipe != null) {
                for (OutputScript output : recipe.getOutputs()) {
                    OutputMapper mapper = output.getOutputMapper();
                    if (mapper != null && !mapper.isEmpty()) {
                        for (Item result : mapper.getResultItems()) {
                            ArrayList<Item> from = mapper.getPatternForResult(result);
                            if (from != null && from.contains(script)) gives = result.getFullName();
                        }
                    } else if (output.getPossibleResultItems() != null && output.getPossibleResultItems().size() == 1) {
                        gives = output.getPossibleResultItems().get(0).getFullName();
                    }
                }
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] rounds: reading the box recipe of " + script.getFullName() + " failed: " + exc);
        }
        OPENS.put(script.getFullName(), gives);
        return gives.isEmpty() ? null : gives;
    }

    /** The recipe a double click runs on this thing, when it takes just the one thing and no tool. */
    private static CraftRecipe recipeOf(Item script) {
        String name = script == null ? null : script.getDoubleClickRecipe();
        if (name == null || name.isBlank()) return null;
        CraftRecipe recipe = ScriptManager.instance.getCraftRecipe(name);
        if (recipe == null || recipe.getInputs().size() != 1) return null;
        InputScript input = recipe.getInputs().get(0);
        return input.isTool() || input.isKeep() || input.getIntAmount() != 1 ? null : recipe;
    }
}
