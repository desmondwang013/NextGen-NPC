package llmnpc;

import se.krka.kahlua.vm.KahluaTable;
import zombie.characters.IsoZombie;

/**
 * Other mods' companions that walk in a zombie's body (2026-11-29: she fought the one from Stay With Me). They
 * are people, not the dead: she does not see them as zombies, fight them, warn of them or clear them away.
 * Stay With Me marks its body with the animation variables NotAloneBody and SurvivorNPC and the mod data notAloneBody.
 * Hostile ones stay zombies to her: they come at him (LLMNPC_Hostiles.lua marks them, see FOE).
 */
public final class OtherNpcs {
    private OtherNpcs() {}

    // SWMSeatPuppet: the stand-in Stay With Me seats in a car for its companion (2026-12-31: she hit it through the car).
    // ALifeActor, ProjectALifeOwned, ProjectALifeActor: Project A-Life's people. Bandit: the Bandits mod's. BTF_NpcId: Before The Fall's, whose
    // mark holds an id, so it counts whatever its value (2027-01-01: she killed every one she saw).
    static final String[] BODY_VARS = { "NotAloneBody", "SurvivorNPC", "SWMSeatPuppet", "ALifeActor", "Bandit" };
    static final String[] BODY_DATA = { "notAloneBody", "swmSeatPuppet", "ProjectALifeOwned", "ProjectALifeActor" };
    static final String[] BODY_DATA_SET = { "BTF_NpcId" };
    /** Set by LLMNPC_Hostiles.lua on a body whose own mod says it is hostile to the player: a zombie to her again. */
    static final String FOE = "LLMNPCFoe";

    /** True when this zombie is another mod's companion. Never throws. */
    public static boolean is(IsoZombie z) {
        if (z == null) return false;
        try {
            // A corpse someone drags (2026-12-31: she hit the one he was carrying). The game stands it up as a
            // zombie that exists only to be held; it is no threat and not hers to fight.
            if (z.isReanimatedForGrappleOnly()) return true;
            KahluaTable md = z.hasModData() ? z.getModData() : null;
            boolean marked = false;
            for (String v : BODY_VARS) if (z.getVariableBoolean(v)) marked = true;
            if (md != null && !marked) {
                for (String k : BODY_DATA) if (Boolean.TRUE.equals(md.rawget(k))) marked = true;
                for (String k : BODY_DATA_SET) if (md.rawget(k) != null) marked = true;
            }
            return marked && !(md != null && Boolean.TRUE.equals(md.rawget(FOE)));
        } catch (Throwable ignored) {
        }
        return false;
    }

    /** A zombie she treats as one: not another mod's companion. */
    public static boolean undead(Object o) {
        return o instanceof IsoZombie z && !is(z);
    }
}
