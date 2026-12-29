package llmnpc;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import llmnpc.brain.MiniLM;
import zombie.GameTime;
import zombie.entity.components.crafting.CraftBench;
import zombie.entity.components.crafting.recipe.CraftRecipeManager;
import zombie.entity.components.crafting.recipe.HandcraftLogic;
import zombie.inventory.InventoryItem;
import zombie.inventory.ItemContainer;
import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.scripting.entity.components.crafting.CraftRecipe;
import zombie.scripting.entity.components.crafting.InputScript;
import zombie.scripting.entity.components.crafting.OutputScript;
import zombie.scripting.objects.Item;

/**
 * Home jobs (Phase 5 by the author's order of 2026-11-14): work that runs a while and reports how far it got.
 * First, crafting: "make 8 wooden handles". The game's own hand-crafting (HandcraftLogic, the same as
 * the crafting window: in-hand and any-surface recipes) does the recipe; this class picks the recipe
 * from her words, plays its action animation for its time, repeats it N times, and says what stopped it.
 *
 * Materials come from her inventory (bags too), containers within reach (one tile, no wall between,
 * as the loot window has them) and items on the floor around her (the game adds those itself).
 * A recipe that needs a surface takes her to the nearest table or counter she can reach.
 */
final class NpcJobs {
    enum Job { NONE, CRAFT, COOK, FORAGE, BUILD, FETCH, WORK }

    static final int MOST_COUNT = 50;
    static final int SURFACE_SEARCH_TILES = 12;
    static final float WALK_MOST_SECONDS = 40f;
    static final float REACH_TILES = 1.6f;
    static final float PILE_TILES = 1.0f;

    private final NpcBody her;
    Job job = Job.NONE;
    private boolean walking;
    private float walkSeconds;
    private String report = "";   // what the brain reads: "made=3,wanted=8,what=Plank,missing=Saw"

    // crafting
    private CraftRecipe recipe;
    private HandcraftLogic logic;
    private int wanted;
    private int made;
    // How well what she made came out (2026-12-13: she should know when she botched one): the game sets a made
    // tool's or weapon's condition by her skill (RecipeCodeOnCreate.minorCondition), so its share of full condition.
    private int condSum, condCount, condWorst = 100;
    private float ticks;           // the vanilla action's clock: GameTime multiplier per frame, as BaseAction
    private float maxTicks;
    private boolean animating;
    private long sound;
    private IsoObject surface;
    // A workbench, furnace, pottery wheel... (2026-11-18): a recipe that needs one is made at the nearest
    // that offers it (its CraftBench lists the recipe), with the game's logic handed that bench.
    private IsoObject bench;
    private CraftBench benchPart;
    private String madeName = "";
    private String actionAnim = "Craft";   // the animation for cooking and foraging steps

    // What a recipe lacks, fetched from the containers nearby (2026-11-17: "she can't look for
    // ingredients herself in the nearby containers"): only when they hold all of it, nearest first.
    // Two fixed ranges (2026-11-17): inside, the containers of the building she is in within 20 tiles;
    // outside, any within 30. Her floor only. The search is the game's squares, not her brain: no tokens.
    static final int FETCH_INDOOR_TILES = 20;
    static final int FETCH_OUTDOOR_TILES = 30;
    static final float FETCH_WALK_MOST_SECONDS = 60f;
    static final int FETCH_MOST_TRIPS = 16;      // a trip to her pile counts too
    static final float FETCH_LOOT_TICKS = 50f;
    private boolean fetching;
    private IsoObject fetchBox;
    private ItemContainer fetchFrom;
    private final List<InventoryItem> fetchItems = new ArrayList<>();
    private final java.util.Set<ItemContainer> fetchSkip = new java.util.HashSet<>();
    private final List<String> fetchedNames = new ArrayList<>();
    private int fetchTrips;
    // Put back afterwards (2026-11-17): what she fetched and did not use up goes back where it came
    // from (a tool, a bottle with some left); from the floor, it is dropped beside her. {item, box, container}
    private final List<Object[]> fetchedFrom = new ArrayList<>();
    private final List<String> returnedNames = new ArrayList<>();
    private boolean returning;
    private String endResult = "", endWhat = "";
    private float fetchTicks;

    NpcJobs(NpcBody her) {
        this.her = her;
    }

    boolean busy() {
        return job != Job.NONE;
    }

    boolean walking() {
        return walking;
    }

    String report() {
        return report;
    }

    void cancel() {
        if (job == Job.NONE) return;
        if (job == Job.FETCH) {
            endFetch(returning ? "none" : "stopped");      // what she fetched stays with her
            return;
        }
        if (job == Job.BUILD) {
            endBuild("stopped");      // another order: the bridge hears it and lets his list wait
            return;
        }
        if (job == Job.WORK) {
            endWork("stopped");
            return;
        }
        stopAnimation();
        fetching = false;
        if (job == Job.CRAFT) resetPile();
        returning = false;          // what she fetched stays with her
        if (job == Job.CRAFT && made > 0) report = craftReport("stopped");
        if (job == Job.COOK) report = cookReport(true);
        if (job == Job.COOK) rememberLeft();
        if (job == Job.FORAGE) report = forageReport("");
        job = Job.NONE;
        walking = false;
        logic = null;
        System.out.println("[LLMNPC] job: stopped");
    }

    /** Her care (a meal, a drink) came first: the item in hand starts over afterwards. */
    void pause() {
        stopAnimation();
        if (job == Job.WORK && workPhase.equals("acting")) {
            her.StopAllActionQueue();       // the bridge does that one again when she is free
            workPhase = "idle";
        }
    }

    /** A fight, a flight or a wound: the job ends, saying how far it got. */
    void interrupt() {
        if (job == Job.NONE) return;
        if (job == Job.FETCH) {
            if (walking) her.careStopKeep();
            endFetch(returning ? "none" : "interrupted");
            return;
        }
        if (job == Job.BUILD) {
            endBuild("interrupted");
            return;
        }
        if (job == Job.WORK) {
            endWork("interrupted");
            return;
        }
        if (walking) her.careStopPath("crafting");
        end("job_interrupted", job == Job.CRAFT ? craftReport("") : job == Job.COOK ? cookReport(true) : forageReport(""));
    }

    void pathFinished() {
        walking = false;
    }

    void pathFailed() {
        walking = false;
        if (job == Job.BUILD || job == Job.WORK) nextStand();
        else if ((job == Job.CRAFT || job == Job.FETCH) && hauling) steerHaul();     // ends it: no way to the pile
        else if ((job == Job.CRAFT || job == Job.FETCH) && fetching) skipFetch();      // that container is shut to her: another
        else if (job == Job.CRAFT && toPile) nextCraft();      // ends it: no way back to her pile
        else if (job == Job.CRAFT && surface != null) endNoSurface();
        else if (job == Job.COOK && !cookPlaced) end("cook_unreachable", cookReport(false));
        else if (job == Job.FORAGE) forageSpot = null;      // that spot is shut to her: another
    }

    /**
     * Her area was not loaded for this many game hours (the player far away; she does not update then):
     * the job goes on as if she had worked meanwhile. Crafting makes what the time and materials allow,
     * foraging finds about 6 an hour. Cooking is left to the stove (the game catches up food there).
     */
    void catchUp(double hours) {
        if (job == Job.CRAFT && logic != null) {
            stopAnimation();
            double minutesEach = Math.max(1, recipe.getTime(her) * 5) / 60.0 / 1.25;   // action ticks at 1x
            int more = (int) Math.min(wanted - made, hours * 60 / Math.max(0.5, minutesEach));
            for (int i = 0; i < more; i++) {
                if (makeOne(new ArrayList<>()) != null) break;
                made++;
            }
            System.out.println("[LLMNPC] job: caught up " + hours + " h of crafting: " + made + " made");
            report = craftReport("");
            if (made >= wanted) end("craft_done", craftReport(""));
        } else if (job == Job.FORAGE) {
            int finds = (int) Math.min(foundWanted - found, Math.round(hours * 6));
            for (int i = 0; i < finds && found < foundWanted; i++) {
                String got = roll();
                if (got.equals("out")) break;
                if (got.startsWith("found:")) {
                    for (String name : got.substring(6).split("/")) if (!name.isEmpty()) foundNames.add(name);
                    found++;
                }
            }
            System.out.println("[LLMNPC] job: caught up " + hours + " h of foraging: " + found + " found");
            report = forageReport("");
            if (found >= foundWanted) end("forage_done", forageReport(""));
        }
    }

    // ---------------------------------------------------------------- crafting

    /** Starts "make <count> <words>". The result names what follows: crafting, or a failure at once. */
    void craft(String words, int count) {
        openingCans = false;
        craft(words, count, null);
    }

    /** True while this craft is opening cans for a meal: her dog's food stays out of it. */
    private boolean openingCans;
    private final List<String> openedNames = new ArrayList<>();

    private void craft(String words, int count, CraftRecipe preset) {
        cancel();
        wanted = Math.max(1, Math.min(MOST_COUNT, count));
        made = 0;
        condSum = 0;
        condCount = 0;
        condWorst = 100;
        madeName = "";
        surface = null;
        bench = null;
        benchPart = null;
        fetching = false;
        fetchTrips = 0;
        wentToFloor = null;
        fetchSkip.clear();
        fetchedNames.clear();
        fetchedFrom.clear();      // what she fetched for his build list and still carries stays with her
        returnedNames.clear();
        returning = false;
        ArrayList<ItemContainer> containers = containers();
        Match match = preset != null ? new Match(preset, 1.0) : findRecipe(clothToRags(words), containers);
        if (match == null) {
            report = "what=" + clean(words);
            her.careResult("craft_unknown");
            return;
        }
        recipe = match.recipe;
        madeName = outputName(recipe);
        if (!CraftRecipeManager.isValidRecipeForCharacter(recipe, her, null, containers)) {
            boolean unlearned = recipe.needToBeLearn() && !her.isRecipeKnown(recipe, true);
            report = "what=" + clean(madeName) + (unlearned ? "" : ",needs=" + clean(skillsNeeded(recipe)));
            her.careResult(unlearned ? "craft_unlearned" : "craft_skill");
            return;
        }
        if (recipe.requiresSpecificWorkstation()) {
            Object[] at = benchFor(recipe, benchesNear());
            if (at == null) {
                report = "what=" + clean(madeName) + ",bench=" + clean(benchName(recipe));
                System.out.println("[LLMNPC] job: craft_bench " + report);
                her.careResult("craft_bench");
                return;
            }
            bench = (IsoObject) at[0];
            benchPart = (CraftBench) at[1];
        }
        job = Job.CRAFT;
        carried.clear();
        hauling = false;
        haulNext = false;
        hauledAny = false;
        toPile = false;
        haulTo = her.getCurrentSquare();
        if (bench != null && bench.getSquare() != null) {
            haulTo = beside(bench.getSquare());
        } else if (recipe.isAnySurfaceCraft()) {
            IsoObject table = nearestSurface(SURFACE_SEARCH_TILES);
            if (table != null && table.getSquare() != null) haulTo = beside(table.getSquare());
        }
        logic = new HandcraftLogic(her, benchPart, bench);
        logic.setRecipe(recipe);
        System.out.println("[LLMNPC] job: craft " + wanted + " x " + recipe.getName() + " (" + madeName + ")");
        report = craftReport("");
        her.careResult("crafting");
        nextCraft();
    }

    /** One more of it: checks the materials, goes to a surface if it needs one, starts the animation. */
    private void nextCraft() {
        // Some of it waits on her pile: back there first, then the make (the floor there is in her reach).
        if (hauledAny && haulTo != null && !nearPile()) {
            if (toPile) {          // walked there once and still not beside it
                end(made > 0 ? "craft_short" : "craft_missing", craftReport("stuck=1,missing=" + clean("a way back to her pile of materials")));
                return;
            }
            toPile = true;
            walkTo(haulTo);
            return;
        }
        toPile = false;
        ArrayList<ItemContainer> containers = containers();
        logic.setContainers(containers);
        logic.updateFloorContainer(containers);
        // A table or counter recipe: what she carries first (no walk for nothing), then to a table, and only
        // there the game's own check, which wants the table beside her (2026-11-16: it failed every one before).
        if (recipe.isAnySurfaceCraft()) {
            List<String> lacks = itemsLacking(recipe, containers);
            if (!lacks.isEmpty()) {
                if (fetchMore(containers)) return;
                end(made > 0 ? "craft_short" : "craft_missing", craftReport((planShort.isEmpty() ? "" : "stuck=1,") + "missing="
                    + clean(planShort.isEmpty() ? String.join(" and ", lacks) : planShort)));
                return;
            }
            IsoObject near = logic.findCraftSurface(her, 2);
            if (near == null) {
                IsoObject table = nearestSurface(SURFACE_SEARCH_TILES);
                if (table == null || table == surface) {
                    end("craft_surface", craftReport("no_surface"));
                    return;
                }
                surface = table;
                walkTo(beside(table.getSquare()));
                return;
            }
            logic.setIsoObject(near);
        }
        // A bench recipe: what she carries first, then to the bench (the game wants her within 3 tiles of it).
        if (bench != null) {
            List<String> lacks = itemsLacking(recipe, containers);
            if (!lacks.isEmpty()) {
                if (fetchMore(containers)) return;
                end(made > 0 ? "craft_short" : "craft_missing", craftReport((planShort.isEmpty() ? "" : "stuck=1,") + "missing="
                    + clean(planShort.isEmpty() ? String.join(" and ", lacks) : planShort)));
                return;
            }
            if (bench.getSquare() == null) {
                end("craft_bench", craftReport("bench=" + clean(benchName(recipe))));
                return;
            }
            if (bench.getSquare().DistToProper(her) >= 2.5f) {
                if (surface == bench) {          // walked there once and still not beside it
                    end("craft_bench", craftReport("bench=" + clean(benchName(recipe)) + ",unreachable=1"));
                    return;
                }
                surface = bench;
                walkTo(beside(bench.getSquare()));
                return;
            }
        }
        List<Object[]> parkedNow = parkAside(containers);   // as the make itself: what stays out of it
        boolean can;
        try {
            logic.updateFloorContainer(containers);
            can = logic.canPerformCurrentRecipe();
        } finally {
            unpark(parkedNow);
            logic.updateFloorContainer(containers);
        }
        if (!can) {
            if (fetchMore(containers)) return;
            String lack = planShort.isEmpty() ? missing(recipe, containers) : planShort;
            // Everything there and still no: the bench itself is not ready (no fuel, no power, not lit).
            if (bench != null && lack.equals("something it needs")) {
                lack = "what the " + benchLabel(bench, recipe) + " needs to run (fuel, heat or power)";
            }
            end(made > 0 ? "craft_short" : "craft_missing", craftReport("missing=" + clean(lack)));
            return;
        }
        if (walking) {
            her.careStopPath("crafting");
            walking = false;
        }
        ticks = 0;
        maxTicks = Math.max(1, recipe.getTime(her) * 5);
        startAnimation();
        her.careResult("crafting");
    }

    /** Could not get to the table, or to the bench. */
    private void endNoSurface() {
        if (bench != null) end("craft_bench", craftReport("bench=" + clean(benchName(recipe)) + ",unreachable=1"));
        else end("craft_surface", craftReport("no_surface"));
    }

    private void walkTo(IsoGridSquare square) {
        walkTo(square, "crafting");
    }

    private float walkX, walkY, walkZ;
    private String walkResult = "";
    private int rewalks;

    private void walkTo(IsoGridSquare square, String result) {
        walking = true;
        walkSeconds = 0;
        rewalks = 0;
        walkX = square.getX() + 0.5f;
        walkY = square.getY() + 0.5f;
        walkZ = square.getZ();
        walkResult = result;
        if (job == Job.FETCH) her.careWalkKeep(walkX, walkY, walkZ); else her.careWalkTo(walkX, walkY, walkZ, result);
    }

    /** Her path was dropped (getting out of a vehicle, a reflex): ask for it again, a few times. */
    private void keepWalking() {
        if (her.pathing() || rewalks >= 5) return;
        rewalks++;
        if (job == Job.FETCH) her.careWalkKeep(walkX, walkY, walkZ); else her.careWalkTo(walkX, walkY, walkZ, walkResult);
    }

    void steer() {
        if (job == Job.CRAFT) steerCraft();
        else if (job == Job.COOK) steerCook();
        else if (job == Job.FORAGE) steerForage();
        else if (job == Job.BUILD) steerBuild();
        else if (job == Job.FETCH) steerFetch();
        else if (job == Job.WORK) steerWork();
    }

    private void steerCraft() {
        if (fetching) {
            steerFetch();
            return;
        }
        if (walking) {
            walkSeconds += her.careFrameSeconds();
            keepWalking();
            IsoGridSquare spot = toPile ? haulTo : surface == null ? null : surface.getSquare();
            if (spot != null && Math.hypot(spot.getX() + 0.5 - her.getX(), spot.getY() + 0.5 - her.getY()) <= (toPile ? PILE_TILES : REACH_TILES)
                    && (toPile || openTo(spot))) {
                her.careStopPath("crafting");
                walking = false;
                nextCraft();
            } else if (walkSeconds > WALK_MOST_SECONDS) {
                her.careStopPath("crafting");
                walking = false;
                if (toPile) nextCraft();      // ends it: no way back to her pile
                else endNoSurface();
            }
            return;
        }
        if (!animating) {
            nextCraft();
            return;
        }
        if (surface != null && surface.getSquare() != null) her.faceThisObject(surface);
        ticks += GameTime.instance.getMultiplier();
        if (ticks < maxTicks) return;
        stopAnimation();
        ArrayList<InventoryItem> outputs = new ArrayList<>();
        String missingNow = makeOne(outputs);
        if (missingNow != null) {
            end(made > 0 ? "craft_short" : "craft_missing", craftReport("missing=" + clean(missingNow)));
            return;
        }
        if (!outputs.isEmpty()) madeName = outputs.get(0).getDisplayName();
        if (openingCans && !outputs.isEmpty()) openedNames.add(outputs.get(0).getDisplayName());
        made++;
        report = craftReport("");
        if (made >= wanted) {
            end("craft_done", craftReport(""));
            return;
        }
        nextCraft();
    }

    /**
     * One make of the current recipe, as the game's crafting action ends one (ISHandcraftAction.performRecipe):
     * null when it was made (what came out added to made), else what she lacks.
     */
    private String makeOne(List<InventoryItem> madeNow) {
        ArrayList<ItemContainer> containers = containers();
        logic.setContainers(containers);
        logic.updateFloorContainer(containers);
        // A table or counter recipe needs the surface handed to the game's logic, as its crafting window does:
        // without it every one of them failed, beside a table too (the recipe sweep, 2026-11-16).
        if (recipe.isAnySurfaceCraft()) logic.setIsoObject(logic.findCraftSurface(her, 2));
        // The game gathers its inputs from the containers again as it makes the thing, so what must stay out of it
        // (her dog's cans while she opens cans for a meal) is set aside for that moment and put back.
        List<Object[]> parked = parkAside(containers);
        boolean done;
        try {
            done = logic.canPerformCurrentRecipe() && logic.performCurrentRecipe();
        } finally {
            unpark(parked);
        }
        if (!done) return missing(recipe, containers);
        ArrayList<InventoryItem> outputs = new ArrayList<>();
        logic.getCreatedOutputItems(outputs);
        for (InventoryItem item : outputs) keep(item);
        completionSound();
        try {
            logic.getRecipeData().luaCallOnCreate(her);
            logic.getRecipeData().processDestroyAndUsedItems(her);
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] job: after-craft step failed: " + exc);
        }
        for (InventoryItem item : outputs) {
            if (item instanceof zombie.inventory.types.Food || item.getConditionMax() <= 1) continue;
            int pct = Math.round(100f * item.getCondition() / item.getConditionMax());
            condSum += pct;
            condCount++;
            condWorst = Math.min(condWorst, pct);
        }
        // As the game does: one thing made remembers what went into it (what taking it apart gives back).
        if (outputs.size() == 1) {
            try {
                var modData = outputs.get(0).getModData();
                for (InventoryItem used : logic.getRecipeData().getAllConsumedItems()) {
                    Object had = modData.rawget(used.getFullType());
                    double n = had instanceof Double d ? d : 0;
                    modData.rawset(used.getFullType(), n + 1);
                }
            } catch (RuntimeException exc) {
                System.out.println("[LLMNPC] job: marking what went in failed: " + exc);
            }
        }
        madeNow.addAll(outputs);
        return null;
    }

    /**
     * Test hook (spike "crafttest"): this recipe made once, at once, by the job's own code, with what she has
     * where she stands; and whether her words find it. "match=same|other:<name>|none;ok=1;made=A/B" or
     * ";ok=0;missing=...". Only when she has no job.
     */
    String craftTest(String recipeName, String words) {
        if (job != Job.NONE) return "busy";
        CraftRecipe r = null;
        for (CraftRecipe each : jobRecipes()) {
            if (each.getName().equals(recipeName)) {
                r = each;
                break;
            }
        }
        if (r == null) return "norecipe";
        StringBuilder out = new StringBuilder();
        Match m = findRecipe(words, containers());
        out.append("match=").append(m == null ? "none" : m.recipe() == r ? "same" : "other:" + m.recipe().getName());
        Match byProduct = findRecipe(outputName(r), containers());   // "make a <what it gives>"
        out.append(";product=").append(byProduct == null ? "none" : byProduct.recipe() == r ? "same"
            : "other:" + byProduct.recipe().getName() + "~" + clean(outputName(byProduct.recipe())));
        out.append(";valid=").append(CraftRecipeManager.isValidRecipeForCharacter(r, her, null, containers()) ? 1 : 0);
        recipe = r;
        Object[] at = r.requiresSpecificWorkstation() ? benchFor(r, benchesNear()) : null;
        if (r.requiresSpecificWorkstation() && at == null) {
            recipe = null;
            return out.append(";ok=0;missing=bench ").append(clean(benchName(r))).toString();
        }
        logic = new HandcraftLogic(her, at == null ? null : (CraftBench) at[1], at == null ? null : (IsoObject) at[0]);
        logic.setRecipe(r);
        try {
            List<InventoryItem> outputs = new ArrayList<>();
            String lack = makeOne(outputs);
            if (lack != null) {
                out.append(";ok=0;missing=").append(clean(lack));
            } else {
                List<String> names = new ArrayList<>();
                for (InventoryItem item : outputs) names.add(item.getFullType() + "@" + (item.getContainer() == her.getInventory()
                    ? "her" : item.getWorldItem() != null ? "floor" : item.getContainer() == null ? "nowhere" : "other"));
                out.append(";ok=1;made=").append(String.join("/", names));
            }
        } catch (RuntimeException exc) {
            out.append(";ok=0;error=").append(clean(String.valueOf(exc)));
        } finally {
            recipe = null;
            logic = null;
        }
        return out.toString();
    }

    /** Test hook (spike): which recipe her words find, without making anything. */
    String matchTest(String words) {
        Match m = findRecipe(words, containers());
        return m == null ? "none" : m.recipe().getName() + "~" + clean(outputName(m.recipe())) + String.format("~%.2f", m.score());
    }

    /** Into her inventory when she can carry it, else on the floor at her feet (she is at home). */
    private void keep(InventoryItem item) {
        float room = her.getMaxWeight() - her.getInventory().getCapacityWeight();
        if (item.getActualWeight() <= room) {
            her.getInventory().AddItem(item);
        } else if (her.getCurrentSquare() != null) {
            her.getCurrentSquare().AddWorldInventoryItem(item, (float) Math.random() * 0.6f + 0.2f,
                (float) Math.random() * 0.6f + 0.2f, 0f);
        }
    }

    private String craftReport(String extra) {
        String out = "made=" + made + ",wanted=" + wanted + ",what=" + clean(openingCans && !openedNames.isEmpty() ? String.join(" and ", openedNames) : madeName)
            + (openingCans ? ",opened=1" : "");
        // The recipe's own name, when it is not what it makes ("Rag" by "Rip Clothing"): her brain then sees
        // which recipe her words found, and can say it more plainly when that was not the one he meant.
        if (recipe != null && !clean(recipe.getTranslationName()).equalsIgnoreCase(clean(madeName))) {
            out += ",recipe=" + clean(recipe.getTranslationName());
        }
        if (!fetchedNames.isEmpty()) out += ",took=" + clean(compact(fetchedNames));
        if (condCount > 0) out += ",cond=" + Math.round((float) condSum / condCount) + ",worst=" + condWorst;
        return extra.isEmpty() ? out : out + "," + extra;
    }

    // ---------------------------------------------------------------- fetching what a recipe lacks

    /**
     * What one more make lacks, looked for in the containers nearby (inside: her building within
     * FETCH_INDOOR_TILES; outside: any within FETCH_OUTDOOR_TILES; her floor; nearest first): when they hold all of it, she walks to the nearest that
     * holds some and takes it. False (she says what she lacks) when they do not hold all of it.
     */
    /** What is still wanted: a test per kind of thing and how many more of it. */
    private static final class Wants {
        final List<java.util.function.Predicate<InventoryItem>> tests = new ArrayList<>();
        final List<Integer> still = new ArrayList<>();
        final List<Boolean> keep = new ArrayList<>();
        final List<String> names = new ArrayList<>();
    }

    /** What she lacks when the containers nearby hold only part of it: only the part they do not hold. */
    private String planShort = "";
    private IsoGridSquare wentToFloor;      // where she last went over to materials too heavy to carry

    /** The inputs of one make of r that what she has does not cover. */
    private Wants lacking(CraftRecipe r, ArrayList<ItemContainer> have) {
        Wants w = new Wants();
        ArrayList<InventoryItem> all = new ArrayList<>();
        CraftRecipeManager.getAllItemsFromContainers(have, all);
        for (InputScript input : r.getInputs()) {
            List<Item> possible = input.getPossibleInputItems();
            if (possible == null || possible.isEmpty()) continue;
            int got = 0;
            for (InventoryItem item : all) {
                if (CraftRecipeManager.isItemValidForInputScript(input, item, her)) got++;
            }
            int need = input.isTool() || input.isKeep() ? 1 : Math.max(1, input.getIntAmount());
            if (got < need) {
                w.tests.add(item -> CraftRecipeManager.isItemValidForInputScript(input, item, her));
                w.still.add(need - got);
                w.keep.add(input.isTool() || input.isKeep());
                w.names.add(inputName(input, possible));
            }
        }
        return w;
    }

    // Where she looks for what a job lacks (a player, 2026-12-26: with a home marked she still had to be shown where
    // the mop was): her floor as before, then the other floors of her building, and at home all of HOME on every
    // floor. A floor up or down counts as this many tiles further, so what is on her floor comes first.
    static final int FETCH_FLOORS = 3;
    static final double FETCH_FLOOR_GAP = 12;
    static final int FETCH_HOME_TILES = 60;

    /** The squares she looks for things on, each with how far it is: {IsoGridSquare, Double}. */
    private List<Object[]> searchSquares() {
        List<Object[]> out = new ArrayList<>();
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return out;
        java.util.Set<IsoGridSquare> seen = new java.util.HashSet<>();
        boolean inside = mine.getBuilding() != null;
        int range = inside ? FETCH_INDOOR_TILES : FETCH_OUTDOOR_TILES;
        for (int dz = -(inside ? FETCH_FLOORS : 0); dz <= (inside ? FETCH_FLOORS : 0); dz++) {
            for (int dx = -range; dx <= range; dx++) {
                for (int dy = -range; dy <= range; dy++) {
                    if (dx * dx + dy * dy > range * range) continue;
                    IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ() + dz);
                    if (sq == null || (inside && sq.getBuilding() != mine.getBuilding())) continue;
                    if (seen.add(sq)) out.add(new Object[] {sq, Math.hypot(dx, dy) + FETCH_FLOOR_GAP * Math.abs(dz)});
                }
            }
        }
        double[] home = llmnpc.brain.Brain.homeBox(her.getX(), her.getY(), her.getZ());
        if (home != null) {
            int x1 = (int) Math.max(Math.floor(home[0]), mine.getX() - FETCH_HOME_TILES), x2 = (int) Math.min(Math.ceil(home[2]), mine.getX() + FETCH_HOME_TILES);
            int y1 = (int) Math.max(Math.floor(home[1]), mine.getY() - FETCH_HOME_TILES), y2 = (int) Math.min(Math.ceil(home[3]), mine.getY() + FETCH_HOME_TILES);
            for (int dz = -FETCH_FLOORS; dz <= FETCH_FLOORS; dz++) {
                for (int x = x1; x < x2; x++) {
                    for (int y = y1; y < y2; y++) {
                        if (!llmnpc.brain.Brain.inHome(x + 0.5, y + 0.5)) continue;
                        IsoGridSquare sq = her.getCell().getGridSquare(x, y, mine.getZ() + dz);
                        if (sq != null && seen.add(sq)) {
                            out.add(new Object[] {sq, Math.hypot(x - mine.getX(), y - mine.getY()) + FETCH_FLOOR_GAP * Math.abs(dz)});
                        }
                    }
                }
            }
        }
        return out;
    }

    /** One container of a thing she may fetch from, and the bags lying in it (and the bags in those). */
    private void addBox(List<Object[]> boxes, IsoObject o, ItemContainer box, double gap, java.util.Set<ItemContainer> reached, int depth) {
        if (box == null || reached.contains(box) || fetchSkip.contains(box)) return;
        if (!box.isEmpty()) boxes.add(new Object[] {o, box, gap});
        if (depth >= 2) return;
        for (InventoryItem item : box.getItems()) {
            if (item instanceof zombie.inventory.types.InventoryContainer bag && bag.getInventory() != null && !bag.getInventory().isEmpty()) {
                addBox(boxes, o, bag.getInventory(), gap + 0.05, reached, depth + 1);
            }
        }
    }

    /** The containers she may fetch from, nearest first, for the Lua jobs' own search (LLMNPC_Work findNear).
     *  all: for putting things away (sorting), the empty ones too, and no bags. */
    ArrayList<ItemContainer> fetchBoxes(boolean all) {
        List<Object[]> boxes = new ArrayList<>();
        java.util.Set<ItemContainer> none = new java.util.HashSet<>();
        for (Object[] at : searchSquares()) {
            IsoGridSquare sq = (IsoGridSquare) at[0];
            for (int i = 0; i < sq.getObjects().size(); i++) {
                IsoObject o = sq.getObjects().get(i);
                if (o instanceof zombie.iso.objects.IsoThumpable th && th.isLockedToCharacter(her)) continue;
                for (int c = 0; c < o.getContainerCount(); c++) {
                    if (all && o.getContainerByIndex(c) != null) boxes.add(new Object[] {o, o.getContainerByIndex(c), at[1]});
                    else if (!all) addBox(boxes, o, o.getContainerByIndex(c), (Double) at[1], none, 0);
                }
            }
        }
        boxes.sort((a, b) -> Double.compare((Double) a[2], (Double) b[2]));
        ArrayList<ItemContainer> out = new ArrayList<>();
        for (Object[] b : boxes) out.add((ItemContainer) b[1]);
        return out;
    }

    /** The thing in the world a container belongs to: its own, or the one the bag it is lies in. */
    private static IsoObject worldParent(ItemContainer c) {
        for (int i = 0; c != null && i < 4; i++) {
            if (c.getParent() != null) return c.getParent();
            InventoryItem bag = c.getContainingItem();
            c = bag == null ? null : bag.getContainer();
        }
        return null;
    }

    /**
     * Where the wanted things are, nearest container first: {IsoObject, ItemContainer, List of items}, only
     * when the containers nearby (inside: her building within FETCH_INDOOR_TILES; outside: any within
     * FETCH_OUTDOOR_TILES; her floor) hold all of it; else null.
     */
    private List<Object[]> plan(Wants w, ArrayList<ItemContainer> have) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return null;
        java.util.Set<ItemContainer> reached = new java.util.HashSet<>(have);
        List<Object[]> boxes = new ArrayList<>();      // {IsoObject, ItemContainer, Double gap}
        // Things lying on the floor count as well, in the same range (2026-11-20: only those within a tile of
        // her did): each square's as one "floor" container, picked up from where they lie.
        java.util.Set<InventoryItem> inReach = new java.util.HashSet<>();
        ArrayList<InventoryItem> reachable = new ArrayList<>();
        CraftRecipeManager.getAllItemsFromContainers(have, reachable);
        inReach.addAll(reachable);
        for (Object[] at : searchSquares()) {
            IsoGridSquare sq = (IsoGridSquare) at[0];
            double gap = (Double) at[1];
            for (int i = 0; i < sq.getObjects().size(); i++) {
                IsoObject o = sq.getObjects().get(i);
                if (o instanceof zombie.iso.objects.IsoThumpable th && th.isLockedToCharacter(her)) continue;
                for (int c = 0; c < o.getContainerCount(); c++) addBox(boxes, o, o.getContainerByIndex(c), gap, reached, 0);
            }
            ItemContainer floor = null;
            IsoObject first = null;
            for (int i = 0; i < sq.getWorldObjects().size(); i++) {
                var thing = sq.getWorldObjects().get(i);
                if (thing == null || thing.getItem() == null || inReach.contains(thing.getItem())) continue;
                if (floor == null) {
                    floor = new ItemContainer("floor", sq, null);
                    first = thing;
                }
                floor.getItems().add(thing.getItem());
            }
            if (floor != null) boxes.add(new Object[] {first, floor, gap});
        }
        boxes.sort((a, b) -> Double.compare((Double) a[2], (Double) b[2]));
        List<Integer> still = new ArrayList<>(w.still);
        int left = 0;
        for (int n : still) left += n;
        List<Object[]> out = new ArrayList<>();
        for (Object[] each : boxes) {
            if (left == 0) break;
            ItemContainer box = (ItemContainer) each[1];
            List<InventoryItem> here = new ArrayList<>();
            for (InventoryItem item : box.getItems()) {
                for (int k = 0; k < w.tests.size(); k++) {
                    if (still.get(k) > 0 && w.tests.get(k).test(item)) {
                        still.set(k, still.get(k) - 1);
                        left--;
                        here.add(item);
                        if (k < w.keep.size() && w.keep.get(k)) tools.add(item);
                        break;
                    }
                }
            }
            if (!here.isEmpty()) out.add(new Object[] {each[0], box, here});
        }
        if (left > 0) {
            List<String> short_ = new ArrayList<>();
            boolean foundSome = false;
            for (int k = 0; k < still.size(); k++) {
                if (still.get(k) < w.still.get(k)) foundSome = true;
                if (still.get(k) > 0 && k < w.names.size()) short_.add((still.get(k) > 1 ? still.get(k) + " " : "") + w.names.get(k));
            }
            planShort = foundSome && !short_.isEmpty() ? String.join(" and ", short_) + " (the rest is in the containers nearby)" : "";
            return null;
        }
        return out;
    }

    /**
     * What one more make lacks, from the containers nearby (plan): when they hold all of it, she walks to the
     * nearest that holds some and takes it. False (she says what she lacks) when they do not hold all of it.
     */
    private boolean fetchMore(ArrayList<ItemContainer> have) {
        planShort = "";
        if (fetchTrips >= FETCH_MOST_TRIPS) return false;
        tools.clear();
        Wants w = lacking(recipe, have);
        if (w.tests.isEmpty()) return false;
        List<Object[]> where = plan(w, have);
        if (where == null || where.isEmpty()) return false;
        IsoObject firstBox = (IsoObject) where.get(0)[0];
        ItemContainer firstFrom = (ItemContainer) where.get(0)[1];
        @SuppressWarnings("unchecked")
        List<InventoryItem> firstItems = (List<InventoryItem>) where.get(0)[2];
        float weight = 0;
        for (InventoryItem item : firstItems) weight += item.getActualWeight();
        float room = her.getMaxWeight() - her.getInventory().getCapacityWeight();
        haulNext = false;
        if (weight > room) {
            // More than fits: what fits now, set down at her pile, then back for the rest (as a build does).
            List<InventoryItem> fits = new ArrayList<>();
            float load = 0;
            for (InventoryItem item : firstItems) {
                if (load + item.getActualWeight() <= room) {
                    fits.add(item);
                    load += item.getActualWeight();
                }
            }
            boolean carrying = false;
            for (InventoryItem item : carried) if (her.getInventory().containsRecursive(item)) carrying = true;
            if (haulTo != null && fits.isEmpty() && carrying) {
                fetchTrips++;
                startHaul();          // set down what she carries, then this
                return true;
            }
            // Too heavy to carry even one, and lying on the ground (logs): a recipe done by hand is done where they
            // lie, as a player walks over to the logs with his saw (2026-12-17: "saw all the logs" stopped at the four
            // within reach, with four more a few tiles off). Her pile is there from now on.
            IsoGridSquare lie = firstBox.getSquare();
            if (job == Job.CRAFT && fits.isEmpty() && "floor".equals(firstFrom.getType()) && bench == null
                    && !recipe.isAnySurfaceCraft() && lie != null && lie != wentToFloor) {
                wentToFloor = lie;
                haulTo = lie;
                hauledAny = true;
                fetchTrips++;
                System.out.println("[LLMNPC] job: too heavy to carry, going over to it at " + lie.getX() + "," + lie.getY());
                return true;
            }
            if (haulTo == null || fits.isEmpty()) {
                // It is there, she cannot carry even one: say so, not that it is missing (a log for a kiln, 2026-11-17).
                List<String> names = new ArrayList<>();
                for (InventoryItem item : firstItems) names.add(item.getDisplayName());
                planShort = String.format("room in your bags for the %s from the %s nearby (you carry %.0f of %.0f)",
                    compact(names).replace("/", ", "), firstFrom.getType(), (double) her.getInventory().getCapacityWeight(), (double) her.getMaxWeight());
                return false;
            }
            firstItems = fits;
            haulNext = true;
        }
        fetching = true;
        fetchTrips++;
        fetchBox = firstBox;
        fetchFrom = firstFrom;
        fetchItems.clear();
        fetchItems.addAll(firstItems);
        fetchTicks = 0;
        List<String> names = new ArrayList<>();
        for (InventoryItem item : firstItems) names.add(item.getDisplayName());
        System.out.println("[LLMNPC] job: fetch " + compact(names) + " from " + fetchFrom.getType()
            + " at " + firstBox.getSquare().getX() + "," + firstBox.getSquare().getY());
        report = craftReport("fetching=" + clean(compact(names)));
        her.careResult("crafting");
        if (nearBox()) {
            if (walking) her.careStopPath("crafting");
            walking = false;
            startFetchLoot();
        } else {
            walkTo(beside(firstBox.getSquare()));
        }
        return true;
    }

    // ---------------------------------------------------------------- fetching for his build list
    // (2026-11-17) Building and painting find what they lack as crafting does: LLMNPC_Build asks for what a
    // build recipe lacks and for named items (a hammer, a paintbrush, the paint), she fetches them before she
    // walks to the spot, and puts back what is left when his list is done. Not an order of her brain's.
    private String fetchPhase = "none";     // fetching, done, missing, stopped, interrupted, returning, returned
    private String fetchLacks = "";
    private final List<Object[]> fetchPlan = new ArrayList<>();
    // More than she can carry at once (2026-11-17: four planks for a crate were too heavy for her): she takes what
    // fits, sets it down at the build spot (haulTo) and goes back for the rest. Tools stay in her hands.
    private final java.util.Set<InventoryItem> tools = new java.util.HashSet<>();
    private final List<InventoryItem> carried = new ArrayList<>();
    private IsoGridSquare haulTo;
    private boolean hauling, haulNext, hauledAny;
    // Crafting carries in trips too (2026-11-20): materials for one make that do not fit in her bags go to a
    // pile where she crafts (haulTo: where she stood, beside the bench, or beside the table), and she crafts there.
    private boolean toPile;

    String fetchPhase() {
        return fetchPhase;
    }

    String fetchLacks() {
        return fetchLacks;
    }

    /** She set things down at the build spot: she builds standing there. */
    boolean fetchHauled() {
        return hauledAny;
    }

    boolean hasFetched() {
        for (Object[] f : fetchedFrom) if (her.getInventory().containsRecursive((InventoryItem) f[0])) return true;
        return false;
    }

    /** What r lacks (r may be null) and the extra items, fetched from the containers nearby. */
    void fetchFor(CraftRecipe r, List<InventoryItem> extra, IsoGridSquare spot) {
        if (job != Job.NONE) interrupt();
        ArrayList<ItemContainer> have = containers();
        haulTo = spot;
        hauledAny = false;
        hauling = false;
        haulNext = false;
        carried.clear();
        tools.clear();
        fetchPlan.clear();
        fetchSkip.clear();
        fetchLacks = "";
        if (r != null) {
            planShort = "";
            Wants w = lacking(r, have);
            if (!w.tests.isEmpty()) {
                List<Object[]> where = plan(w, have);
                if (where == null) {
                    fetchLacks = planShort.isEmpty() ? missing(r, have) : planShort;
                    fetchPhase = "missing";
                    System.out.println("[LLMNPC] job: fetch for " + r.getName() + ": not near, " + fetchLacks);
                    return;
                }
                fetchPlan.addAll(where);
            }
        }
        java.util.Set<InventoryItem> planned = new java.util.HashSet<>();
        for (Object[] e : fetchPlan) planned.addAll(asItems(e[2]));
        for (InventoryItem item : extra) {
            if (item == null || planned.contains(item) || her.getInventory().containsRecursive(item)) continue;
            ItemContainer from = item.getContainer();
            IsoObject fromThing = worldParent(from);
            if (from == null || fromThing == null) continue;
            Object[] entry = null;
            for (Object[] e : fetchPlan) if (e[1] == from) entry = e;
            if (entry == null) {
                entry = new Object[] {fromThing, from, new ArrayList<InventoryItem>()};
                fetchPlan.add(entry);
            }
            asItems(entry[2]).add(item);
            planned.add(item);
            tools.add(item);
        }
        if (fetchPlan.isEmpty()) {
            fetchPhase = "done";
            return;
        }
        // Materials for it already in her pack (fetched before a reload, or his gift) can be set down at the spot
        // to make room, as what she fetches can (2026-11-17: a reload mid-fetch left her too full to go on).
        if (r != null && haulTo != null) {
            for (InventoryItem item : her.getInventory().getItems()) {
                if (her.isEquipped(item)) continue;
                for (InputScript input : r.getInputs()) {
                    if (!input.isTool() && !input.isKeep() && CraftRecipeManager.isItemValidForInputScript(input, item, her)) {
                        carried.add(item);
                        break;
                    }
                }
            }
        }
        fetchPlan.sort((a, b) -> Double.compare(gapTo((IsoObject) a[0]), gapTo((IsoObject) b[0])));
        recipe = r;
        job = Job.FETCH;
        fetchPhase = "fetching";
        returning = false;
        nextFetchTrip();
    }

    @SuppressWarnings("unchecked")
    private static List<InventoryItem> asItems(Object o) {
        return (List<InventoryItem>) o;
    }

    private double gapTo(IsoObject o) {
        IsoGridSquare sq = o.getSquare();
        return sq == null ? Double.MAX_VALUE : Math.hypot(sq.getX() + 0.5 - her.getX(), sq.getY() + 0.5 - her.getY());
    }

    private void nextFetchTrip() {
        if (fetchPlan.isEmpty()) {
            endFetch("done");
            return;
        }
        Object[] e = fetchPlan.remove(0);
        fetchBox = (IsoObject) e[0];
        fetchFrom = (ItemContainer) e[1];
        fetchItems.clear();
        float room = her.getMaxWeight() - her.getInventory().getCapacityWeight();
        List<InventoryItem> rest = new ArrayList<>();
        for (InventoryItem item : asItems(e[2])) {
            if (rest.isEmpty() && item.getActualWeight() <= room) {
                fetchItems.add(item);
                room -= item.getActualWeight();
            } else {
                rest.add(item);
            }
        }
        if (!rest.isEmpty()) {
            fetchPlan.add(0, new Object[] {e[0], e[1], rest});
            if (fetchItems.isEmpty()) {
                if (haulTo != null && !carried.isEmpty()) {
                    startHaul();          // set down what she carries, then this
                    return;
                }
                fetchLacks = "room to carry it";
                endFetch("missing");
                return;
            }
            haulNext = haulTo != null;
            if (!haulNext) {
                fetchLacks = "room to carry it";
                endFetch("missing");
                return;
            }
        }
        List<String> names = new ArrayList<>();
        for (InventoryItem item : fetchItems) names.add(item.getDisplayName());
        System.out.println("[LLMNPC] job: fetch " + compact(names) + " from " + fetchFrom.getType() + " (for his build list)");
        fetching = true;
        fetchTicks = 0;
        if (nearBox()) {
            if (walking) her.careStopKeep();
            walking = false;
            startFetchLoot();
        } else {
            walkTo(beside(fetchBox.getSquare()), "fetching");
        }
    }

    /** His list is done or waits: what she fetched for it and still carries goes back where it came from. */
    void returnFetched() {
        if (job != Job.NONE) return;
        List<Object[]> left = new ArrayList<>();
        for (Object[] f : fetchedFrom) if (her.getInventory().containsRecursive((InventoryItem) f[0])) left.add(f);
        fetchedFrom.clear();
        if (left.isEmpty()) return;
        fetchedFrom.addAll(left);
        returnedNames.clear();
        job = Job.FETCH;
        returning = true;
        fetchPhase = "returning";
        List<String> names = new ArrayList<>();
        for (Object[] f : left) names.add(((InventoryItem) f[0]).getDisplayName());
        System.out.println("[LLMNPC] job: putting back " + compact(names) + " (his build list is done)");
        nextReturn();
    }

    private void endFetch(String phase) {
        if (walking) her.careStopKeep();
        stopAnimation();
        hauling = false;
        haulNext = false;
        fetching = false;
        returning = false;
        fetchBox = null;
        fetchFrom = null;
        fetchItems.clear();
        fetchPlan.clear();
        job = Job.NONE;
        walking = false;
        fetchPhase = phase;
        System.out.println("[LLMNPC] job: fetch " + phase + (fetchLacks.isEmpty() ? "" : ": " + fetchLacks));
    }

    /** Stops her walk; fetching for his list leaves what her brain's step last heard as it was. */
    private void stopWalk() {
        if (job == Job.FETCH) her.careStopKeep();
        else her.careStopPath("crafting");
    }

    /** Nothing stands between her square and that one. Near enough is not at it: coming in from the porch she
     *  stopped a tile from the stove with the kitchen wall between them and cooked through it (2026-12-23). */
    private boolean openTo(IsoGridSquare spot) {
        IsoGridSquare mine = her.getCurrentSquare();
        // Next to it: the game's "blocked" answer is only about two squares that touch.
        return mine != null && Math.abs(mine.getX() - spot.getX()) <= 1 && Math.abs(mine.getY() - spot.getY()) <= 1
            && (mine == spot || !mine.isBlockedTo(spot));
    }

    private boolean nearBox() {
        IsoGridSquare spot = fetchBox == null ? null : fetchBox.getSquare();
        IsoGridSquare mine = her.getCurrentSquare();
        if (spot == null || mine == null) return false;
        return spot.getZ() == mine.getZ() && Math.hypot(spot.getX() + 0.5 - her.getX(), spot.getY() + 0.5 - her.getY()) <= REACH_TILES
            && (spot == mine || !mine.isBlockedTo(spot));
    }

    private void startHaul() {
        haulNext = false;
        hauling = true;
        fetching = true;
        String where = job == Job.CRAFT ? "her pile where she crafts" : "the build spot";
        System.out.println("[LLMNPC] job: carrying " + carried.size() + " things to " + where + " first");
        walkTo(haulTo, job == Job.CRAFT ? "crafting" : "fetching");
    }

    /** Could not get to the spot with what she carries: a build's fetch ends, or the craft does. */
    private void haulFailed() {
        if (job == Job.CRAFT) {
            if (walking) her.careStopPath("crafting");
            walking = false;
            hauling = false;
            fetching = false;
            end(made > 0 ? "craft_short" : "craft_missing", craftReport("stuck=1,missing=" + clean("a way back to her pile of materials")));
            return;
        }
        fetchLacks = "a way to the spot";
        endFetch("missing");
    }

    /** At the build spot (or her craft pile): what she carried there is set down on the floor, then back for the rest. */
    private void steerHaul() {
        IsoGridSquare mine = her.getCurrentSquare();
        boolean there = mine != null && Math.hypot(haulTo.getX() + 0.5 - her.getX(), haulTo.getY() + 0.5 - her.getY()) <= 1.0;
        if (walking && !there) {
            walkSeconds += her.careFrameSeconds();
            keepWalking();
            if (walkSeconds > FETCH_WALK_MOST_SECONDS) haulFailed();
            return;
        }
        if (walking) stopWalk();
        walking = false;
        if (!there) {
            haulFailed();
            return;
        }
        List<String> names = new ArrayList<>();
        for (InventoryItem item : carried) {
            if (!her.getInventory().containsRecursive(item)) continue;
            if (her.getPrimaryHandItem() == item) her.setPrimaryHandItem(null);
            if (her.getSecondaryHandItem() == item) her.setSecondaryHandItem(null);
            item.getContainer().DoRemoveItem(item);
            haulTo.AddWorldInventoryItem(item, (float) Math.random() * 0.6f + 0.2f, (float) Math.random() * 0.6f + 0.2f, 0f);
            names.add(item.getDisplayName());
            fetchedFrom.removeIf(f -> f[0] == item);      // set down for the build: not hers to carry back
        }
        her.getInventory().setDrawDirty(true);
        System.out.println("[LLMNPC] job: set down " + compact(names) + (job == Job.CRAFT ? " at her pile" : " at the build spot"));
        if (!names.isEmpty()) hauledAny = true;
        carried.clear();
        hauling = false;
        fetching = false;
        if (job == Job.CRAFT) nextCraft();
        else nextFetchTrip();
    }

    private void steerFetch() {
        if (hauling) {
            steerHaul();
            return;
        }
        if (fetchBox == null || fetchBox.getSquare() == null || fetchFrom == null) {
            skipFetch();
            return;
        }
        if (walking) {
            walkSeconds += her.careFrameSeconds();
            keepWalking();
            if (nearBox()) {
                stopWalk();
                walking = false;
                startFetchLoot();
            } else if (walkSeconds > FETCH_WALK_MOST_SECONDS) {
                stopWalk();
                walking = false;
                skipFetch();
            }
            return;
        }
        if (!animating) {                 // her path ended, or her care paused the looting
            if (nearBox()) startFetchLoot();
            else skipFetch();
            return;
        }
        her.faceThisObject(fetchBox);
        fetchTicks += GameTime.instance.getMultiplier();
        if (fetchTicks < FETCH_LOOT_TICKS) return;
        stopAnimation();
        if (returning) {
            putBack();
            return;
        }
        List<String> took = new ArrayList<>();
        boolean floor = isFloor(fetchFrom);
        for (InventoryItem item : fetchItems) {
            if (floor) {
                // Off the floor: picked up as the game's grab does; afterwards it goes down beside her, not back.
                var thing = item.getWorldItem();
                if (thing == null || thing.getSquare() == null) continue;
                NpcHands.pickUp(thing, her);
                fetchedFrom.add(new Object[] {item, fetchBox, null});
            } else {
                if (item.getContainer() != fetchFrom) continue;
                NpcHands.take(item, her);
                fetchedFrom.add(new Object[] {item, fetchBox, fetchFrom});
            }
            took.add(item.getDisplayName());
            if (!tools.contains(item)) carried.add(item);
        }
        System.out.println("[LLMNPC] job: took " + compact(took) + (recipe == null ? "" : " for " + recipe.getName()));
        fetchedNames.addAll(took);
        if (took.isEmpty()) fetchSkip.add(fetchFrom);
        fetching = false;
        fetchBox = null;
        fetchFrom = null;
        fetchItems.clear();
        if (haulNext && haulTo != null && (job == Job.FETCH || !took.isEmpty())) startHaul();
        else if (job == Job.FETCH) nextFetchTrip();
        else nextCraft();
    }

    /** The things on the floor of one square, gathered as a container for a fetch (plan). */
    private static boolean isFloor(ItemContainer c) {
        return c != null && c.getParent() == null && "floor".equals(c.getType());
    }

    /** On her craft pile: the game's crafting counts only the floor right by her (2026-11-20: 1.6 tiles off, it
     * missed the pile and she carried it all again). */
    private boolean nearPile() {
        return haulTo != null && Math.hypot(haulTo.getX() + 0.5 - her.getX(), haulTo.getY() + 0.5 - her.getY()) <= PILE_TILES;
    }

    /** A craft is over: what is on her pile stays there. */
    private void resetPile() {
        hauling = false;
        haulNext = false;
        hauledAny = false;
        toPile = false;
        carried.clear();
    }

    /** The craft is over: what she fetched and still carries goes back first; false when nothing does. */
    private boolean startReturn(String result, String what) {
        List<Object[]> left = new ArrayList<>();
        for (Object[] f : fetchedFrom) {
            if (her.getInventory().containsRecursive((InventoryItem) f[0])) left.add(f);
        }
        fetchedFrom.clear();
        if (left.isEmpty()) return false;
        stopAnimation();
        if (walking) her.careStopPath("crafting");
        walking = false;
        returning = true;
        endResult = result;
        endWhat = what;
        fetchedFrom.addAll(left);
        List<String> names = new ArrayList<>();
        for (Object[] f : left) names.add(((InventoryItem) f[0]).getDisplayName());
        System.out.println("[LLMNPC] job: putting back " + compact(names));
        report = what + ",returning=" + clean(compact(names));
        her.careResult("crafting");
        nextReturn();
        return true;
    }

    private void nextReturn() {
        for (Object[] f : new ArrayList<>(fetchedFrom)) {
            if (f[2] == null || f[1] == null || ((IsoObject) f[1]).getSquare() == null) {
                drop((InventoryItem) f[0]);
                fetchedFrom.remove(f);
            }
        }
        if (fetchedFrom.isEmpty() && job == Job.FETCH) {
            endFetch("returned");
            return;
        }
        if (fetchedFrom.isEmpty()) {
            String result = endResult, what = endWhat;
            if (!returnedNames.isEmpty()) what += ",returned=" + clean(compact(returnedNames));
            returning = false;
            end(result, what);
            return;
        }
        Object[] nearest = null;
        double gap = Double.MAX_VALUE;
        for (Object[] f : fetchedFrom) {
            IsoGridSquare sq = ((IsoObject) f[1]).getSquare();
            double d = Math.hypot(sq.getX() + 0.5 - her.getX(), sq.getY() + 0.5 - her.getY());
            if (d < gap) {
                gap = d;
                nearest = f;
            }
        }
        fetchBox = (IsoObject) nearest[1];
        fetchFrom = (ItemContainer) nearest[2];
        fetchItems.clear();
        for (Object[] f : fetchedFrom) if (f[2] == fetchFrom) fetchItems.add((InventoryItem) f[0]);
        fetching = true;
        fetchTicks = 0;
        if (nearBox()) {
            startFetchLoot();
        } else {
            walkTo(beside(fetchBox.getSquare()));
        }
    }

    /** At the container it came from: back in, or beside her when it has no room now. */
    private void putBack() {
        List<String> back = new ArrayList<>();
        for (InventoryItem item : fetchItems) {
            if (!her.getInventory().containsRecursive(item)) continue;
            if (her.getPrimaryHandItem() == item) her.setPrimaryHandItem(null);
            if (her.getSecondaryHandItem() == item) her.setSecondaryHandItem(null);
            if (!fetchFrom.hasRoomFor(her, item)) {
                drop(item);
                continue;
            }
            item.getContainer().DoRemoveItem(item);
            fetchFrom.AddItem(item);
            back.add(item.getDisplayName());
        }
        fetchFrom.setDrawDirty(true);
        her.getInventory().setDrawDirty(true);
        if (fetchFrom.getParent() != null) zombie.inventory.ItemPickerJava.updateOverlaySprite(fetchFrom.getParent());
        System.out.println("[LLMNPC] job: put back " + compact(back) + " in " + fetchFrom.getType());
        returnedNames.addAll(back);
        ItemContainer box = fetchFrom;
        fetchedFrom.removeIf(f -> f[2] == box);
        fetching = false;
        fetchBox = null;
        fetchFrom = null;
        fetchItems.clear();
        nextReturn();
    }

    /** Onto the floor beside her (what came off the floor, or what no longer fits where it was). */
    private void drop(InventoryItem item) {
        if (!her.getInventory().containsRecursive(item) || her.getCurrentSquare() == null) return;
        if (her.getPrimaryHandItem() == item) her.setPrimaryHandItem(null);
        if (her.getSecondaryHandItem() == item) her.setSecondaryHandItem(null);
        item.getContainer().DoRemoveItem(item);
        her.getCurrentSquare().AddWorldInventoryItem(item, (float) Math.random() * 0.6f + 0.2f,
            (float) Math.random() * 0.6f + 0.2f, 0f);
        returnedNames.add(item.getDisplayName() + " on the floor");
    }

    private void startFetchLoot() {
        fetchTicks = 0;
        animating = true;
        her.faceThisObject(fetchBox);
        her.setHideWeaponModel(true);
        her.setVariable("PerformingAction", "Loot");
        String position = isFloor(fetchFrom) ? "Low" : fetchFrom.getContainerPosition();
        her.setVariable("LootPosition", position == null ? "Mid" : position);
        her.setVariable("IsPerformingAnAction", true);
    }

    /** That container could not be reached or gave nothing: the next one, or what she lacks. */
    private void skipFetch() {
        if (returning) {                 // she cannot get back to it: those stay with her
            ItemContainer box = fetchFrom;
            fetchedFrom.removeIf(f -> f[2] == box);
            stopAnimation();
            fetching = false;
            fetchBox = null;
            fetchFrom = null;
            fetchItems.clear();
            nextReturn();
            return;
        }
        if (job == Job.FETCH) {
            fetchLacks = "a way to the " + (fetchFrom == null ? "container" : fetchFrom.getType()) + " that holds it";
            endFetch("missing");
            return;
        }
        if (fetchFrom != null) fetchSkip.add(fetchFrom);
        stopAnimation();
        fetching = false;
        fetchBox = null;
        fetchFrom = null;
        fetchItems.clear();
        nextCraft();
    }

    private void end(String result, String what) {
        if (job == Job.CRAFT && !returning && !result.equals("job_interrupted") && startReturn(result, what)) return;
        returning = false;
        stopAnimation();
        fetching = false;
        if (job == Job.CRAFT) resetPile();
        endingAs = result;
        if (job == Job.COOK) rememberLeft();
        endingAs = "";
        job = Job.NONE;
        walking = false;
        logic = null;
        report = what;
        System.out.println("[LLMNPC] job: " + result + " " + what);
        her.careResult(result);
    }

    private void startAnimation() {
        var script = recipe == null || job != Job.CRAFT ? null : recipe.getTimedActionScript();
        String anim = script != null && script.getActionAnim() != null ? script.getActionAnim() : actionAnim;
        animating = true;
        her.setHideWeaponModel(true);
        her.setVariable("PerformingAction", anim);
        if (script != null && script.getAnimVarKey() != null) her.setVariable(script.getAnimVarKey(), script.getAnimVarVal());
        her.setVariable("IsPerformingAnAction", true);
        sound = 0;
        // As the game's crafting action (ISHandcraftAction): a sound timed for the action's start plays now; one
        // timed for the animation plays on its cues (onAnimEvent). Playing every sound once here left the
        // per-stroke ones (sawing, hammering) silent after their first stroke (2026-11-20).
        if (script != null && script.getSound() != null && script.getSoundTime() == zombie.scripting.objects.ActionSoundTime.ACTION_START) {
            playActionSound(script.getSound());
        }
    }

    private void playActionSound(String name) {
        try {
            if (sound != 0) her.stopOrTriggerSound(sound);
            sound = her.playSound(name);
        } catch (RuntimeException exc) {
            sound = 0;
        }
    }

    /** Her animation's cues while she crafts: the sounds the game times to them (ISHandcraftAction.animEvent). */
    void onAnimEvent(String event) {
        if (!animating || job != Job.CRAFT || recipe == null) return;
        var script = recipe.getTimedActionScript();
        if (script == null || script.getSound() == null) return;
        var time = script.getSoundTime();
        if (("StartActionAnim".equals(event) && time == zombie.scripting.objects.ActionSoundTime.ANIMATION_START)
                || ("PlayActionSound".equals(event) && time == zombie.scripting.objects.ActionSoundTime.ANIMATION_EVENT)) {
            playActionSound(script.getSound());
        }
    }

    /** The game's sound for one thing finished (ISHandcraftAction:perform's completion sound). */
    private void completionSound() {
        var script = recipe == null ? null : recipe.getTimedActionScript();
        if (script == null || script.getCompletionSound() == null) return;
        try {
            her.playSound(script.getCompletionSound());
        } catch (RuntimeException exc) {
            // a missing sound is no reason to stop crafting
        }
    }

    private void stopAnimation() {
        if (sound != 0) {
            her.stopOrTriggerSound(sound);
            sound = 0;
        }
        if (animating) {
            animating = false;
            her.setHideWeaponModel(false);
            her.clearVariable("PerformingAction");
            var script = recipe == null || job != Job.CRAFT ? null : recipe.getTimedActionScript();
            if (script != null && script.getAnimVarKey() != null) her.clearVariable(script.getAnimVarKey());
            if (buildVarKey != null) her.clearVariable(buildVarKey);
            buildVarKey = null;
            her.clearVariable("LootPosition");
            her.setVariable("IsPerformingAnAction", false);
        }
    }

    // ---------------------------------------------------------------- building
    // Building for the player (2026-11-16): he holds a build cursor (the game's build window, or a mod's
    // such as Neat Building: both hand the game the same cursor) and presses the middle mouse button, and she
    // builds that thing there. The bridge (LLMNPC_Build.lua) keeps his list and does the game's own placing at
    // the end (ISBuildIsoEntity:create, which takes the materials); this walks her beside the spot and plays the
    // work for the recipe's time. It is not an order of her brain's: what her brain is doing is left as it was
    // (following him, she follows again afterwards), and how it went reaches her brain through the bridge.
    static final float BUILD_WALK_MOST_SECONDS = 90f;
    static final float BUILD_READY_MOST_SECONDS = 5f;
    static final float BUILD_SOUND_EVERY_SECONDS = 6f;
    static final int BUILD_SOUND_RADIUS = 15;   // as the game's build action: zombies near hear the work
    private final List<int[]> buildStands = new ArrayList<>();
    private int standAt;
    private float buildFaceX, buildFaceY;
    private String buildPhase = "none";   // walking, working, ready (for the bridge to place it), none
    private String buildEnd = "";          // why it ended here: unreachable, interrupted, stopped, timeout, done, failed
    private String buildAnim = "BuildLow";
    private String buildVarKey;            // set while her build animation runs
    private String buildVarName, buildVarValue;
    private String buildSoundName = "";
    private boolean buildQuiet;
    private float buildSeconds;

    /**
     * Build at a spot: stands is "x,y,z;x,y,z..." (squares beside it she may work from, any order), face the
     * point she faces while working, ticks the game's action time. Starts walking, or working if she is on one.
     */
    void build(float faceX, float faceY, String stands, float maxActionTicks, String anim, String varKey, String varValue,
               String soundName) {
        build(faceX, faceY, stands, maxActionTicks, anim, varKey, varValue, soundName, false);
    }

    /** quiet: no noise zombies hear (painting, wallpapering, plastering: only hammering and sawing carry). */
    void build(float faceX, float faceY, String stands, float maxActionTicks, String anim, String varKey, String varValue,
               String soundName, boolean quiet) {
        buildQuiet = quiet;
        if (job != Job.NONE && job != Job.BUILD) interrupt();   // her brain's job ends, saying how far it got
        else if (job == Job.BUILD) endBuild("stopped");
        readStands(stands);
        buildFaceX = faceX;
        buildFaceY = faceY;
        maxTicks = Math.max(1, maxActionTicks);
        buildAnim = anim == null || anim.isEmpty() ? "BuildLow" : anim;
        buildVarName = varKey == null || varKey.isEmpty() ? null : varKey;
        buildVarValue = varValue;
        buildSoundName = soundName == null ? "" : soundName;
        buildEnd = "";
        job = Job.BUILD;
        standAt = -1;
        System.out.println("[LLMNPC] job: build at " + faceX + "," + faceY + " from " + buildStands.size() + " spots, "
            + maxTicks + " ticks");
        nextStand();
    }

    /** The squares beside a spot she may work from ("x,y,z;x,y,z..."), nearest her first. */
    private void readStands(String stands) {
        buildStands.clear();
        for (String part : (stands == null ? "" : stands).split(";")) {
            String[] p = part.split(",");
            if (p.length < 3) continue;
            try {
                buildStands.add(new int[]{Integer.parseInt(p[0].trim()), Integer.parseInt(p[1].trim()), Integer.parseInt(p[2].trim())});
            } catch (NumberFormatException ignored) {
                // a bad square is left out
            }
        }
        buildStands.sort((a, b) -> Double.compare(Math.hypot(a[0] + 0.5 - her.getX(), a[1] + 0.5 - her.getY()),
            Math.hypot(b[0] + 0.5 - her.getX(), b[1] + 0.5 - her.getY())));
    }

    /** The next square beside it to work from, nearest first; none left: she cannot get there. */
    private void nextStand() {
        if (job != Job.BUILD && job != Job.WORK) return;
        standAt++;
        if (standAt >= buildStands.size()) {
            if (job == Job.WORK) endWork("unreachable"); else endBuild("unreachable");
            return;
        }
        int[] s = buildStands.get(standAt);
        IsoGridSquare sq = her.getCell().getGridSquare(s[0], s[1], s[2]);
        if (sq == null) {
            nextStand();
            return;
        }
        if (job == Job.WORK) workPhase = "walking"; else buildPhase = "walking";
        if (onStand(s)) {
            if (job == Job.WORK) arriveWork(); else startBuilding();
            return;
        }
        walking = true;
        walkSeconds = 0;
        rewalks = 0;
        walkX = s[0] + 0.5f;
        walkY = s[1] + 0.5f;
        walkZ = s[2];
        her.careWalkKeep(walkX, walkY, walkZ);
    }

    private boolean onStand(int[] s) {
        IsoGridSquare mine = her.getCurrentSquare();
        return mine != null && mine.getX() == s[0] && mine.getY() == s[1] && mine.getZ() == s[2];
    }

    private void startBuilding() {
        if (walking) {
            her.careStopKeep();
            walking = false;
        }
        buildPhase = "working";
        ticks = 0;
        buildSeconds = BUILD_SOUND_EVERY_SECONDS;   // the first sound at once
        animating = true;
        her.setHideWeaponModel(true);
        her.setVariable("PerformingAction", buildAnim);
        if (buildVarName != null) {
            her.setVariable(buildVarName, buildVarValue);
            buildVarKey = buildVarName;
        }
        her.setVariable("IsPerformingAnAction", true);
    }

    private void steerBuild() {
        float frame = her.careFrameSeconds();
        if (buildPhase.equals("walking")) {
            walkSeconds += frame;
            int[] s = buildStands.get(standAt);
            if (onStand(s)) {
                startBuilding();
            } else if (walking) {
                if (!her.pathing() && rewalks < 5) {
                    rewalks++;
                    her.careWalkKeep(walkX, walkY, walkZ);
                }
                if (walkSeconds > BUILD_WALK_MOST_SECONDS) {
                    her.careStopKeep();
                    walking = false;
                    endBuild("unreachable");
                }
            } else {
                nextStand();   // the path ended short of it
            }
            return;
        }
        if (buildPhase.equals("working")) {
            if (!animating) {
                float done = ticks;   // a meal or a drink came first (pause): back to it where she was
                startBuilding();
                ticks = done;
            }
            her.faceLocationF(buildFaceX, buildFaceY);
            ticks += GameTime.instance.getMultiplier();
            buildSeconds += frame;
            if (buildSeconds >= BUILD_SOUND_EVERY_SECONDS) {
                buildSeconds = 0;
                if (!buildSoundName.isEmpty()) {
                    if (sound != 0) her.stopOrTriggerSound(sound);
                    try {
                        sound = her.playSound(buildSoundName);
                    } catch (RuntimeException exc) {
                        sound = 0;
                    }
                }
                if (!buildQuiet) {
                    zombie.WorldSoundManager.instance.addSound(her, (int) her.getX(), (int) her.getY(), (int) her.getZ(),
                        BUILD_SOUND_RADIUS, BUILD_SOUND_RADIUS);
                }
            }
            if (ticks >= maxTicks) {
                stopAnimation();
                buildPhase = "ready";
                buildSeconds = 0;
            }
            return;
        }
        if (buildPhase.equals("ready")) {
            buildSeconds += frame;
            if (buildSeconds > BUILD_READY_MOST_SECONDS) endBuild("timeout");   // the bridge never answered
        }
    }

    /** The bridge placed it (or could not): the job ends. */
    void buildFinished(boolean ok) {
        if (job == Job.BUILD) endBuild(ok ? "done" : "failed");
    }

    private void endBuild(String why) {
        stopAnimation();
        if (walking) her.careStopKeep();
        walking = false;
        job = Job.NONE;
        buildPhase = "none";
        buildEnd = why;
        System.out.println("[LLMNPC] job: build ended: " + why);
    }

    String buildPhase() {
        return job == Job.BUILD ? buildPhase : "none";
    }

    String buildEnd() {
        return buildEnd;
    }

    /**
     * What stops her building this recipe with what she has where she stands: "" when nothing does, else
     * "unlearned", "skill=Carpentry 3" or "missing=4 Plank and Hammer" (the game's own build logic checks).
     */
    String buildNeeds(CraftRecipe r) {
        if (r == null) return "";
        ArrayList<ItemContainer> list = containers();
        if (r.needToBeLearn() && !her.isRecipeKnown(r, true)) return "unlearned";
        if (!CraftRecipeManager.isValidRecipeForCharacter(r, her, null, list)) return "skill=" + clean(skillsNeeded(r));
        zombie.entity.components.build.BuildLogic check = new zombie.entity.components.build.BuildLogic(her, null, null);
        check.setManualSelectInputs(false);
        check.setContainers(list);
        check.setRecipe(r);
        check.updateFloorContainer(list);
        if (!check.canPerformCurrentRecipe()) return "missing=" + clean(missing(r, list));
        return "";
    }

    /** Her inventory, bags and the containers right beside her: what a build of hers may use. */
    /**
     * For his build list: what she carries, the containers beside her, and what lies loose on the floor within a
     * tile (as the game's floor list in the loot window: the build check counts none of it otherwise, and planks
     * she had set down beside the spot were "lacking", 2026-11-17).
     */
    ArrayList<ItemContainer> jobContainers() {
        ArrayList<ItemContainer> list = containers();
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return list;
        ItemContainer floor = null;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null || (sq != mine && mine.isBlockedTo(sq))) continue;
                for (int i = 0; i < sq.getWorldObjects().size(); i++) {
                    var wo = sq.getWorldObjects().get(i);
                    if (wo == null || wo.getItem() == null) continue;
                    if (floor == null) {
                        floor = new ItemContainer("floor", mine, null);
                        list.add(floor);
                    }
                    floor.getItems().add(wo.getItem());
                }
            }
        }
        return list;
    }

    // ---------------------------------------------------------------- the game's own actions
    // Jobs done with the game's own timed actions (2026-11-20: she should be able to learn and do most jobs):
    // barricading, chopping trees, reading, filling water, scrapping furniture... The bridge (LLMNPC_Work.lua)
    // picks each target and runs the game's action on her, with its animation, time, sounds, XP and result; this
    // walks her beside the target and holds the job while the action runs, so another order of her brain's, a
    // fight or a meal ends or pauses it as it does her other jobs.
    static final float WORK_WALK_MOST_SECONDS = 60f;
    static final float WORK_IDLE_SECONDS = 0.3f;
    private String workPhase = "none";   // walking, arrived, acting, idle (the action is over), none
    private String workEnd = "";          // why it ended here: unreachable, interrupted, stopped, or the bridge's word
    private float workIdleSeconds;

    /** Walk to the nearest of these squares she can reach ("x,y,z;..."; "" stays put), then "arrived". */
    void workAt(String stands) {
        if (job == Job.BUILD) endBuild("stopped");
        else if (job != Job.NONE && job != Job.WORK) cancel();
        if (walking) her.careStopKeep();
        walking = false;
        readStands(stands);
        job = Job.WORK;
        workEnd = "";
        standAt = -1;
        if (buildStands.isEmpty()) {
            workPhase = "arrived";
            return;
        }
        nextStand();
    }

    private void arriveWork() {
        if (walking) her.careStopKeep();
        walking = false;
        workPhase = "arrived";
    }

    /** The bridge started the game's action on her: the job holds until her action list is empty. */
    void workActing() {
        if (job != Job.WORK) return;
        workPhase = "acting";
        workIdleSeconds = 0;
    }

    /** The bridge is done with the job (or gave up): why, for the record. */
    void workDone(String why) {
        if (job == Job.WORK) endWork(why == null || why.isEmpty() ? "done" : why);
    }

    String workPhase() {
        return job == Job.WORK ? workPhase : "none";
    }

    String workEnd() {
        return workEnd;
    }

    private void endWork(String why) {
        her.StopAllActionQueue();
        if (walking) her.careStopKeep();
        walking = false;
        job = Job.NONE;
        workPhase = "none";
        workEnd = why;
        System.out.println("[LLMNPC] job: work ended: " + why);
    }

    private void steerWork() {
        float frame = her.careFrameSeconds();
        if (workPhase.equals("walking")) {
            walkSeconds += frame;
            int[] s = buildStands.get(standAt);
            if (onStand(s)) {
                arriveWork();
            } else if (walking) {
                if (!her.pathing() && rewalks < 5) {
                    rewalks++;
                    her.careWalkKeep(walkX, walkY, walkZ);
                }
                if (walkSeconds > WORK_WALK_MOST_SECONDS) {
                    her.careStopKeep();
                    walking = false;
                    nextStand();
                }
            } else {
                nextStand();   // the path ended short of it
            }
            return;
        }
        if (workPhase.equals("acting")) {
            if (!her.getCharacterActions().isEmpty()) {
                workIdleSeconds = 0;
            } else if ((workIdleSeconds += frame) > WORK_IDLE_SECONDS) {
                workPhase = "idle";
            }
        }
    }

    // ---------------------------------------------------------------- cooking

    // Cooking (2026-11-15): raw food she carries into a working stove, a lit barbecue or fireplace, or a
    // lit campfire; the game cooks it there (Food.update, by the container's heat). She waits by it and
    // takes each piece out once cooked, before it burns; a stove she switched on she switches off.
    static final int HEAT_SEARCH_TILES = 20;
    static final double COOK_MOST_HOURS = 3.0;
    private IsoObject heat;
    private ItemContainer heatBox;
    private boolean cookPlaced;
    private boolean turnedOn;
    private double cookStartHours;
    private float stepTicks;
    private final List<InventoryItem> cooking = new ArrayList<>();
    private final java.util.Set<InventoryItem> heatBefore = new java.util.HashSet<>();
    private final List<String> cooked = new ArrayList<>();
    private String heatName = "";

    /** "cook" [a word from its name]: what she carries that is raw and cookable, or that one kind. */
    /** "Put it on and leave" (2026-12-23: "feed the chickens while it cooks"): once the food is on the heat the
     *  step is done, and a later cook step goes back for it. */
    private boolean cookLeave, leftOnPurpose;

    void cookLeave(String words) {
        cook(words);
        if (job == Job.COOK) cookLeave = true;
    }

    void cook(String words) {
        cancel();
        cookLeave = false;
        cooking.clear();
        cooked.clear();
        heatBefore.clear();
        cookPlaced = false;
        turnedOn = false;
        heat = null;
        heatBox = null;
        heatName = "";
        List<String> asked = tokens(words);
        boolean microwaveOk = true;
        for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
            // Frozen is fine: it thaws on the heat first, as for the player (2026-12-14: she would not cook a frozen
            // pork chop).
            if (!(item instanceof zombie.inventory.types.Food food) || !food.isCookable() || food.isCooked() || food.isBurnt()
                    || food.isRotten()) continue;
            if (!asked.isEmpty() && overlap(asked, tokens(food.getDisplayName())) < 0.5) continue;
            cooking.add(food);
            if (food.isBadInMicrowave()) microwaveOk = false;
            if (cooking.size() >= 6) break;
        }
        // Tainted water in a pot or kettle she carries is boiled clean on the same heat (2026-11-20: everything
        // but burning, car repair and digging): the game purifies it there once hot (InventoryItem's heat update).
        boolean waterAsked = asked.contains("water") || asked.contains("boil");
        for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
            if (cooking.size() >= 6) break;
            if (!boils(item)) continue;
            if (!asked.isEmpty() && !waterAsked && overlap(asked, tokens(item.getDisplayName())) < 0.5) continue;
            cooking.add(item);
            microwaveOk = false;      // metal pots stay out of the microwave
        }
        // Food someone else put on the heat (2026-12-28: he put meat in the oven and asked her to take it out when done;
        // cook only knew what she carried or had left there herself). She watches it like her own.
        leftItems.removeIf(item -> item.getContainer() != leftBox || leftBox == null);
        if (cooking.isEmpty() && leftItems.isEmpty()) adoptOnHeat(asked);
        // What a stopped cook of hers left on the heat: she goes back for it, with anything new on the same heat.
        leftItems.removeIf(item -> item.getContainer() != leftBox || leftBox == null);
        if (!leftItems.isEmpty() && leftHeat != null && leftHeat.getSquare() != null) {
            heat = leftHeat;
            heatBox = leftBox;
            heatName = leftName;
            turnedOn = leftTurnedOn;
            resumed.clear();
            resumed.addAll(leftItems);
            leftItems.clear();
            leftHeat = null;
            leftBox = null;
            if (cooking.isEmpty()) {
                cooking.addAll(resumed);
                heatBefore.addAll(heatBox.getItems());
                heatBefore.removeAll(resumed);
                resumed.clear();
                cookPlaced = true;
            }
            job = Job.COOK;
            cookStartHours = GameTime.getInstance().getWorldAgeHours();
            report = cookReport(false);
            System.out.println("[LLMNPC] job: cook: back to " + cooking.size() + " left on the " + heatName);
            her.careResult("cooking");
            walkTo(beside(heat.getSquare()), "cooking");
            return;
        }
        if (cooking.isEmpty()) {
            // Only cans: a meal is opening them, with a can opener, by the game's own recipe (2026-12-10).
            int cans = sealedCans(asked);
            if (cans > 0) {
                CraftRecipe open = openCanRecipe();
                if (open != null && hasCanOpener()) {
                    System.out.println("[LLMNPC] job: cook: nothing raw, opening " + Math.min(2, cans) + " can(s)");
                    openingCans = true;
                    openedNames.clear();
                    craft("", Math.min(2, cans), open);
                    return;
                }
                report = "what=" + clean(words) + ",cans=" + cans + ",opener=0";
                her.careResult("cook_nothing");
                return;
            }
            // What she has of that name and why it will not cook: a rotten pork chop was "nothing raw", and her brain
            // made up that it was already prepared (2026-11-26).
            String state = "";
            for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
                if (!(item instanceof zombie.inventory.types.Food food) || asked.isEmpty()
                        || overlap(asked, tokens(food.getDisplayName())) < 0.5) continue;
                state = food.isRotten() ? "rotten" : food.isBurnt() ? "burnt" : food.isCooked() ? "cooked already"
                    : food.isFrozen() ? "frozen" : !food.isCookable() ? "not something you cook" : "";
                if (!state.isEmpty()) {
                    state = clean(food.getDisplayName()) + " is " + state;
                    break;
                }
            }
            report = "what=" + clean(words) + (state.isEmpty() ? "" : ",state=" + state);
            her.careResult("cook_nothing");
            return;
        }
        String why = findHeat(microwaveOk);
        if (heat == null) {
            report = cookReport(false) + ",why=" + why;
            her.careResult(why.equals("no_power") ? "cook_no_power" : why.equals("unlit") ? "cook_unlit" : "cook_no_heat");
            return;
        }
        job = Job.COOK;
        cookStartHours = GameTime.getInstance().getWorldAgeHours();
        report = cookReport(false);
        System.out.println("[LLMNPC] job: cook " + cooking.size() + " at " + heatName);
        her.careResult("cooking");             // before the walk: setting a result stops any path
        walkTo(beside(heat.getSquare()), "cooking");
    }

    // The cans the game's "Open Canned Food" opens (recipes_cannedFood.txt), but dog food: that is for the dog.
    static final String DOG_CAN = "Base.Dogfood";
    private static final java.util.Set<String> PEOPLE_CANS = java.util.Set.of("Base.TinnedBeans", "Base.CannedBolognese",
        "Base.CannedCarrots2", "Base.CannedChili", "Base.CannedCorn", "Base.CannedFruitCocktail", "Base.CannedFruitBeverage",
        "Base.CannedMilk", "Base.CannedMushroomSoup", "Base.CannedPeaches", "Base.CannedPeas", "Base.CannedPineapple",
        "Base.CannedPotato2", "Base.TinnedSoup", "Base.CannedTomato2", "Base.TunaTin");

    /** The sealed cans for people she carries that fit his words (any, when he named none or said "can"). */
    private int sealedCans(List<String> asked) {
        boolean any = asked.isEmpty() || asked.contains("can") || asked.contains("cans") || asked.contains("canned")
            || asked.contains("tin") || asked.contains("food") || asked.contains("something") || asked.contains("meal");
        int n = 0;
        for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
            if (!PEOPLE_CANS.contains(item.getFullType())) continue;
            if (any || overlap(asked, tokens(item.getDisplayName())) >= 0.5) n++;
        }
        return n;
    }

    private boolean hasCanOpener() {
        for (InventoryItem item : her.getInventory().getAllRecurse(i -> true)) {
            if (item.hasTag(zombie.scripting.objects.ItemTag.CAN_OPENER) && !item.isBroken()) return true;
        }
        return false;
    }

    private CraftRecipe openCanRecipe() {
        for (CraftRecipe r : jobRecipes()) if (r.getName().equals("OpenCannedFood")) return r;
        return null;
    }

    /** A free square next to this one, open to it and nearest her: furniture squares cannot be walked to. */
    private IsoGridSquare beside(IsoGridSquare target) {
        IsoGridSquare best = target;
        double bestGap = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) continue;
                IsoGridSquare sq = her.getCell().getGridSquare(target.getX() + dx, target.getY() + dy, target.getZ());
                if (sq == null || !sq.isFree(false) || sq.isBlockedTo(target)) continue;
                double gap = Math.hypot(sq.getX() - her.getX(), sq.getY() - her.getY()) + (dx != 0 && dy != 0 ? 0.5 : 0);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = sq;
                }
            }
        }
        return best;
    }

    /** The nearest heat she can cook on, into heat; else a reason: no_power, unlit or none. */
    private String findHeat(boolean microwaveOk) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return "none";
        String why = "none";
        double best = Double.MAX_VALUE;
        for (int dx = -HEAT_SEARCH_TILES; dx <= HEAT_SEARCH_TILES; dx++) {
            for (int dy = -HEAT_SEARCH_TILES; dy <= HEAT_SEARCH_TILES; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null) continue;
                for (int i = 0; i < sq.getObjects().size(); i++) {
                    IsoObject o = sq.getObjects().get(i);
                    String usable = heatState(o, microwaveOk);
                    if (usable == null) continue;
                    if (!usable.equals("ok")) {
                        if (why.equals("none") || usable.equals("no_power")) why = usable;
                        continue;
                    }
                    double gap = Math.hypot(dx, dy) + (sq.getBuilding() != mine.getBuilding() ? 6 : 0);
                    if (gap < best) {
                        best = gap;
                        heat = o;
                    }
                }
            }
        }
        if (heat == null) return why;
        ItemContainer camp = heat.getContainerByType("campfire");
        heatBox = camp != null ? camp : heat.getContainer();
        heatName = heat instanceof zombie.iso.objects.IsoStove st ? (st.isMicrowave() ? "microwave" : "stove")
            : heat instanceof zombie.iso.objects.IsoBarbecue ? "barbecue" : heat instanceof zombie.iso.objects.IsoFireplace
            ? "fireplace" : "campfire";
        return "ok";
    }

    /** Food already on a heat near her, put there by someone else: taken over as if a stopped cook of hers had left
     *  it (leftItems), so the cook that follows waits by it and takes each piece out when it is done. Pieces matching
     *  the words asked for first; when none match ("food", "meat"), everything cooking on the nearest heat. */
    private void adoptOnHeat(List<String> asked) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return;
        double best = Double.MAX_VALUE;
        IsoObject found = null;
        ItemContainer foundBox = null;
        List<InventoryItem> foundItems = null;
        for (int dx = -HEAT_SEARCH_TILES; dx <= HEAT_SEARCH_TILES; dx++) {
            for (int dy = -HEAT_SEARCH_TILES; dy <= HEAT_SEARCH_TILES; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null) continue;
                for (int i = 0; i < sq.getObjects().size(); i++) {
                    IsoObject o = sq.getObjects().get(i);
                    if (!"ok".equals(heatState(o, true))) continue;
                    ItemContainer camp = o.getContainerByType("campfire");
                    ItemContainer box = camp != null ? camp : o.getContainer();
                    if (box == null) continue;
                    List<InventoryItem> all = new ArrayList<>(), named = new ArrayList<>();
                    for (InventoryItem item : box.getItems()) {
                        if (!(item instanceof zombie.inventory.types.Food food) || food.isRotten()
                                || !(food.isCookable() || food.isCooked() || food.isBurnt())) continue;
                        all.add(item);
                        if (!asked.isEmpty() && overlap(asked, tokens(food.getDisplayName())) >= 0.5) named.add(item);
                    }
                    if (all.isEmpty()) continue;
                    double gap = Math.hypot(dx, dy) + (sq.getBuilding() != mine.getBuilding() ? 6 : 0) - (named.isEmpty() ? 0 : 100);
                    if (gap < best) {
                        best = gap;
                        found = o;
                        foundBox = box;
                        foundItems = named.isEmpty() ? all : named;
                    }
                }
            }
        }
        if (found == null) return;
        leftHeat = found;
        leftBox = foundBox;
        leftItems.clear();
        for (InventoryItem item : foundItems) if (leftItems.size() < 6) leftItems.add(item);
        leftName = found instanceof zombie.iso.objects.IsoStove st ? (st.isMicrowave() ? "microwave" : "stove")
            : found instanceof zombie.iso.objects.IsoBarbecue ? "barbecue" : found instanceof zombie.iso.objects.IsoFireplace
            ? "fireplace" : "campfire";
        leftTurnedOn = false;
        // An oven he loaded but did not switch on: she switches it on, and off again when the food is out.
        if (found instanceof zombie.iso.objects.IsoStove stove && !stove.Activated()) {
            stove.PlayToggleSound();
            stove.Toggle();
            leftTurnedOn = true;
        }
        System.out.println("[LLMNPC] job: cook: taking over " + leftItems.size() + " on the " + leftName + " that someone else put there");
    }

    /** "ok" when she can cook on it now, a reason when it is heat she cannot use, null when it is no heat. */
    private static String heatState(IsoObject o, boolean microwaveOk) {
        if (o instanceof zombie.iso.objects.IsoStove stove) {
            ItemContainer box = stove.getContainer();
            if (box == null || stove.isBroken()) return null;
            if (!"stove".equals(box.getType()) && !"microwave".equals(box.getType())) return null;
            if (stove.isMicrowave() && !microwaveOk) return null;
            return box.isPowered() ? "ok" : "no_power";
        }
        if (o instanceof zombie.iso.objects.IsoBarbecue bbq) {
            if (bbq.isLit()) return "ok";
            return bbq.isPropaneBBQ() && bbq.hasPropaneTank() ? "ok" : "unlit";
        }
        if (o instanceof zombie.iso.objects.IsoFireplace fire) return fire.isLit() ? "ok" : "unlit";
        ItemContainer camp = o.getContainerByType("campfire");
        if (camp != null) return camp.getTemperature() > 1.6f ? "ok" : "unlit";
        return null;
    }

    private void steerCook() {
        if (heat == null || heat.getSquare() == null || heatBox == null) {
            end("cook_no_heat", cookReport(true));
            return;
        }
        if (walking) {
            walkSeconds += her.careFrameSeconds();
            keepWalking();
            IsoGridSquare spot = heat.getSquare();
            if (Math.hypot(spot.getX() + 0.5 - her.getX(), spot.getY() + 0.5 - her.getY()) <= REACH_TILES + 0.4 && openTo(spot)) {
                her.careStopPath("cooking");
                walking = false;
            } else if (walkSeconds > WALK_MOST_SECONDS) {
                her.careStopPath("cooking");
                walking = false;
                end("cook_unreachable", cookReport(false));
            }
            return;
        }
        her.faceThisObject(heat);
        if (!cookPlaced) {
            if (!animating) {
                actionAnim = "Loot";
                her.setVariable("LootPosition", "Mid");
                startAnimation();
                stepTicks = 0;
                safePlay(heat instanceof zombie.iso.objects.IsoStove ? "StoveDoorOpen" : null);
            }
            stepTicks += GameTime.instance.getMultiplier();
            if (stepTicks < 60) return;
            stopAnimation();
            heatBefore.addAll(heatBox.getItems());
            heatBefore.removeAll(resumed);      // what she left on it before is hers to take out too
            List<InventoryItem> placed = new ArrayList<>();
            for (InventoryItem item : cooking) {
                ItemContainer from = item.getContainer();
                if (from == null || !heatBox.hasRoomFor(her, item)) continue;
                from.DoRemoveItem(item);
                heatBox.AddItem(item);
                if (item instanceof zombie.inventory.types.Food food) food.setChef(her.getFullName());
                placed.add(item);
            }
            cooking.clear();
            cooking.addAll(placed);
            for (InventoryItem item : resumed) if (item.getContainer() == heatBox) cooking.add(item);
            resumed.clear();
            if (cooking.isEmpty()) {
                end("cook_full", cookReport(false));
                return;
            }
            if (heat instanceof zombie.iso.objects.IsoStove stove) {
                safePlay("StoveDoorClose");
                if (!stove.Activated()) {
                    stove.PlayToggleSound();
                    stove.Toggle();
                    turnedOn = true;
                }
            } else if (heat instanceof zombie.iso.objects.IsoBarbecue bbq && !bbq.isLit()) {
                bbq.turnOn();
                turnedOn = true;
            }
            cookPlaced = true;
            if (cookLeave) {
                cookLeave = false;
                leftOnPurpose = true;
                end("cook_left", cookReport(true));     // end() remembers what is on the heat
                return;
            }
            report = cookReport(false);
            her.careResult("cooking");
            return;
        }
        // Frozen food thaws on the heat only when its age is updated, which in single player the game does when someone
        // looks in (a player opening the oven); waiting by it, she looks in now and then (2026-12-14: a frozen pork
        // chop sat 5 game hours in a hot oven, still frozen).
        if ((stepTicks += GameTime.instance.getMultiplier()) >= 60) {
            stepTicks = 0;
            for (InventoryItem item : heatBox.getItems()) {
                if (item instanceof zombie.inventory.types.Food food && food.isFrozen()) food.updateAge();
            }
        }
        // Waiting by it: each piece out once cooked (a cooked replacement item counts as that piece).
        List<InventoryItem> ready = new ArrayList<>();
        for (InventoryItem item : heatBox.getItems()) {
            if (!cooking.contains(item) && heatBefore.contains(item)) continue;
            boolean done = !boils(item) && (item.isCooked() || item.isBurnt() || !item.isCookable()
                || (item.getMinutesToCook() > 0 && item.getCookingTime() >= item.getMinutesToCook()));
            if (done) ready.add(item);
        }
        for (InventoryItem item : ready) {
            heatBox.DoRemoveItem(item);
            her.getInventory().AddItem(item);
            var fluid = item.getFluidContainer();   // a pot of tainted water came out boiled clean
            String name = item.getDisplayName();
            if (item.isBurnt() && !name.toLowerCase().contains("burnt")) name += " (burnt: you left it on too long)";
            cooked.add(fluid != null && !fluid.isEmpty() ? name + " of water, now boiled clean" : name);
            cooking.remove(item);
            heatBefore.add(item);
        }
        cooking.removeIf(item -> item.getContainer() != heatBox);
        if (!ready.isEmpty()) report = cookReport(false);
        boolean waiting = !cooking.isEmpty();
        for (InventoryItem item : heatBox.getItems()) if (!heatBefore.contains(item)) waiting = true;
        if (!waiting) {
            switchOff();
            end("cooked", cookReport(false));
            return;
        }
        if (GameTime.getInstance().getWorldAgeHours() - cookStartHours > COOK_MOST_HOURS || !"ok".equals(heatState(heat, true))) {
            end("cook_cold", cookReport(true));
        }
    }

    /** A pot or kettle (cookable) holding tainted water: boiled on the heat until it is clean. */
    static boolean boils(InventoryItem item) {
        var fc = item.getFluidContainer();
        return fc != null && !fc.isEmpty() && fc.contains(zombie.entity.components.fluids.Fluid.TaintedWater)
            && item.hasTag(zombie.scripting.objects.ItemTag.COOKABLE);
    }

    private void switchOff() {
        if (!turnedOn) return;
        if (heat instanceof zombie.iso.objects.IsoStove stove && stove.Activated()) {
            stove.PlayToggleSound();
            stove.Toggle();
        } else if (heat instanceof zombie.iso.objects.IsoBarbecue bbq && bbq.isLit()) {
            bbq.turnOff();
        }
        turnedOn = false;
    }

    private void safePlay(String sound) {
        if (sound == null) return;
        try {
            her.playSound(sound);
        } catch (RuntimeException ignored) {
            // a missing sound is no reason to stop cooking
        }
    }

    // What a stopped cook left on the heat (2026-12-14: told to cook again 3 s after she put the mutton in, the
    // new cook found nothing to cook, and the oven stayed on until it burned). The next cook goes back for it; her
    // brain hears of it (leftCooking).
    private IsoObject leftHeat;
    private ItemContainer leftBox;
    private final List<InventoryItem> leftItems = new ArrayList<>();
    private final List<InventoryItem> resumed = new ArrayList<>();
    private boolean leftTurnedOn;
    private String leftName = "";
    private int leftCount;

    private String endingAs = "";

    private void rememberLeft() {
        if (!cookPlaced || heatBox == null) return;
        List<InventoryItem> still = new ArrayList<>();
        for (InventoryItem item : cooking) if (item.getContainer() == heatBox) still.add(item);
        if (still.isEmpty()) return;
        leftHeat = heat;
        leftBox = heatBox;
        leftItems.clear();
        leftItems.addAll(still);
        leftTurnedOn = turnedOn;
        leftName = heatName;
        leftCount++;
        if (!"cook_left".equals(endingAs)) leftOnPurpose = false;
        System.out.println("[LLMNPC] job: cook stopped, left " + still.size() + " on the " + heatName);
    }

    /** "<n>:<names>|<heat>|<on>[|1]" while something she left is still on the heat, else ""; the last 1: left on purpose. */
    String leftCooking() {
        leftItems.removeIf(item -> item.getContainer() != leftBox || leftBox == null);
        if (leftItems.isEmpty() || leftHeat == null) return "";
        List<String> names = new ArrayList<>();
        for (InventoryItem item : leftItems) names.add(item.getDisplayName());
        boolean on = !(leftHeat instanceof zombie.iso.objects.IsoStove st) || st.Activated();
        return leftCount + ":" + clean(String.join("/", names)) + "|" + leftName + "|" + (on ? 1 : 0) + (leftOnPurpose ? "|1" : "");
    }

    private String cookReport(boolean stopped) {
        List<String> still = new ArrayList<>();
        for (InventoryItem item : cooking) still.add(item.getDisplayName());
        String out = "cooked=" + clean(String.join("/", cooked)) + ",at=" + heatName;
        if (!still.isEmpty()) out += "," + (stopped && cookPlaced ? "left=" : "raw=") + clean(String.join("/", still));
        return out;
    }

    // ---------------------------------------------------------------- foraging

    // Foraging (2026-11-15): she walks about the area around where she was told, and as she goes the
    // game's own forage tables (forageSystem, through LLMNPC_ForageRoll in LLMNPC_Forage.lua) say what
    // she finds: by zone, month, weather and her Foraging level; each find counts down the zone's stock.
    // Pace from the game's numbers: about 3 finds per 100 tiles walked in woods, and one at least every
    // 50 s of searching.
    static final float FIND_PER_TILE = 0.03f;
    static final float FIND_AT_LEAST_SECONDS = 50f;
    static final int FORAGE_MOST = 40;
    static final double FORAGE_MOST_HOURS = 4.0;
    private float forageX, forageY, forageZ;
    private int forageRadius;
    private int found, foundWanted;
    private final List<String> foundNames = new ArrayList<>();
    private IsoGridSquare forageSpot;
    private float lastX, lastY;
    private float chance;
    private float sinceFind;
    private int outInRow;
    private boolean picking;
    private double forageStartHours;

    void forage(int count, int radius) {
        cancel();
        job = Job.FORAGE;
        forageX = her.getX();
        forageY = her.getY();
        forageZ = her.getZ();
        forageRadius = Math.max(4, Math.min(30, radius));
        foundWanted = Math.max(1, Math.min(FORAGE_MOST, count));
        found = 0;
        foundNames.clear();
        forageSpot = null;
        chance = 0;
        sinceFind = 0;
        outInRow = 0;
        picking = false;
        lastX = her.getX();
        lastY = her.getY();
        forageStartHours = GameTime.getInstance().getWorldAgeHours();
        report = forageReport("");
        System.out.println("[LLMNPC] job: forage " + foundWanted + " within " + forageRadius);
        her.careResult("foraging");
    }

    private void steerForage() {
        if (picking) {
            stepTicks += GameTime.instance.getMultiplier();
            if (stepTicks < 50) return;          // vanilla ISForageAction: 50 ticks
            stopAnimation();
            picking = false;
            String got = roll();
            if (got.startsWith("found:")) {
                outInRow = 0;
                for (String name : got.substring(6).split("/")) if (!name.isEmpty()) foundNames.add(name);
                found++;
                report = forageReport("");
                if (found >= foundWanted) {
                    end("forage_done", forageReport(""));
                    return;
                }
            } else if (got.equals("out") && ++outInRow >= 4) {
                end(found > 0 ? "forage_done" : "forage_out", forageReport("out"));
                return;
            }
            if (her.getInventory().getCapacityWeight() >= her.getMaxWeight()) {
                end("forage_done", forageReport("full"));
                return;
            }
            her.careResult("foraging");
            return;
        }
        if (GameTime.getInstance().getWorldAgeHours() - forageStartHours > FORAGE_MOST_HOURS) {
            end(found > 0 ? "forage_done" : "forage_none", forageReport("time"));
            return;
        }
        float frame = her.careFrameSeconds();
        float moved = (float) Math.hypot(her.getX() - lastX, her.getY() - lastY);
        lastX = her.getX();
        lastY = her.getY();
        chance = moved < 2f ? moved * FIND_PER_TILE : 0;   // this frame's tiles walked
        sinceFind += frame;
        if (Math.random() < chance || sinceFind > FIND_AT_LEAST_SECONDS) {
            sinceFind = 0;
            if (walking) {
                her.careStopPath("foraging");
                walking = false;
            }
            picking = true;
            stepTicks = 0;
            actionAnim = "Forage";
            startAnimation();
            safePlay("ForagingPickup");
            return;
        }
        if (walking) {
            walkSeconds += frame;
            keepWalking();
            if (forageSpot == null || walkSeconds > 20
                    || Math.hypot(forageSpot.getX() + 0.5 - her.getX(), forageSpot.getY() + 0.5 - her.getY()) < 1.2) {
                her.careStopPath("foraging");
                walking = false;
                forageSpot = null;
            }
            return;
        }
        forageSpot = nextForageSpot();
        if (forageSpot == null) return;
        walkTo(forageSpot, "foraging");
    }

    /** A free outdoor square in her area, a few tiles from where she stands. */
    private IsoGridSquare nextForageSpot() {
        for (int tries = 0; tries < 12; tries++) {
            double angle = Math.random() * Math.PI * 2, reach = 3 + Math.random() * 5;
            int x = (int) (her.getX() + Math.cos(angle) * reach), y = (int) (her.getY() + Math.sin(angle) * reach);
            if (Math.hypot(x - forageX, y - forageY) > forageRadius) continue;
            IsoGridSquare sq = her.getCell().getGridSquare(x, y, (int) forageZ);
            if (sq != null && sq.isFree(false) && sq.getRoom() == null) return sq;
        }
        return null;
    }

    /** The game's forage tables, through the mod's Lua: "found:Name/Name", "none", "out" or "nozone". */
    private String roll() {
        try {
            Object fn = zombie.Lua.LuaManager.getFunctionObject("LLMNPC_ForageRoll");
            if (fn == null) return "none";
            var ret = zombie.Lua.LuaManager.caller.protectedCall(zombie.Lua.LuaManager.thread, fn, her,
                (double) her.getX(), (double) her.getY());
            if (ret.isSuccess() && !ret.isEmpty() && ret.getFirst() instanceof String text) {
                System.out.println("[LLMNPC] forage roll: " + text);
                return text;
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] forage roll failed: " + exc);
        }
        return "none";
    }

    private String forageReport(String extra) {
        String out = "found=" + found + ",wanted=" + foundWanted + ",items=" + clean(String.join("/", foundNames));
        return extra.isEmpty() ? out : out + ",why=" + extra;
    }

    /** Her inventory and bags, then containers within a tile with no wall between (the loot window's). */
    private ArrayList<ItemContainer> containers() {
        ArrayList<ItemContainer> list = new ArrayList<>();
        list.add(her.getInventory());
        for (InventoryItem item : her.getInventory().getItems()) {
            if (item instanceof zombie.inventory.types.InventoryContainer bag && bag.getInventory() != null) list.add(bag.getInventory());
        }
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return list;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null || (sq != mine && mine.isBlockedTo(sq))) continue;
                for (int i = 0; i < sq.getObjects().size(); i++) {
                    IsoObject o = sq.getObjects().get(i);
                    for (int c = 0; c < o.getContainerCount(); c++) {
                        ItemContainer container = o.getContainerByIndex(c);
                        if (container == null) continue;
                        if (o instanceof zombie.iso.objects.IsoThumpable t && t.isLockedToCharacter(her)) continue;
                        list.add(container);
                    }
                }
            }
        }
        return list;
    }

    /** Her dog's cans while she opens cans for a meal, taken out for one make: (item, the container it was in). */
    private List<Object[]> parkAside(ArrayList<ItemContainer> containers) {
        List<Object[]> parked = new ArrayList<>();
        if (!openingCans) return parked;
        for (ItemContainer c : containers) {
            if (c != her.getInventory() && !(c.getContainingItem() != null && c.getContainingItem().getContainer() == her.getInventory())) continue;
            for (InventoryItem item : new ArrayList<>(c.getItems())) {
                boolean aside = DOG_CAN.equals(item.getFullType());
                if (!aside || her.isEquipped(item)) continue;
                c.Remove(item);
                parked.add(new Object[]{item, c});
            }
        }
        return parked;
    }

    private void unpark(List<Object[]> parked) {
        for (Object[] p : parked) {
            InventoryItem item = (InventoryItem) p[0];
            ItemContainer c = (ItemContainer) p[1];
            if (item.getContainer() == null) c.AddItem(item);
        }
    }

    private record Match(CraftRecipe recipe, double score) {}

    /** The hand or surface recipe whose name or product best matches her words; what she can make
     * now first, then what she knows, then any (so the brain hears "you'd need to learn it"). */
    /** "Rip the t-shirt into rags": the game's recipe is Rip Clothing, and neither its words nor the meaning model
     *  found it from the garment's name (2026-11-26). */
    static String clothToRags(String words) {
        List<String> t = tokens(words);
        boolean tear = false, cloth = false;
        for (String w : tokens("rip tear shred rag")) if (t.contains(w)) tear = true;
        // Bed sheets have a recipe of their own, "Rip Sheet" (2026-12-14: "rip sheets into rags" went to Rip Clothing,
        // which wanted clothes); where the game has none, they are cloth like the rest.
        if (tear && t.contains(tokens("sheet").get(0))
                && zombie.scripting.ScriptManager.instance.getCraftRecipe("RipSheets") != null) {
            return "rip sheet";
        }
        for (String w : tokens("shirt tshirt top sheet jeans pants trousers skirt dress sweater hoodie jacket clothes clothing"
                + " garment tank blouse sock")) {
            if (t.contains(w)) cloth = true;
        }
        return tear && cloth ? "rip clothing" : words;
    }

    private Match findRecipe(String words, ArrayList<ItemContainer> containers) {
        List<String> asked = tokens(words);
        if (asked.isEmpty()) return null;
        Match best = null;
        double bestRank = 0;
        IsoObject table = new HandcraftLogic(her, null, null).findCraftSurface(her, 2);
        List<Object[]> benches = benchesNear();
        for (CraftRecipe r : jobRecipes()) {
            List<String> named = tokens(r.getTranslationName()), product = tokens(outputName(r));
            double score = Math.max(overlap(asked, named), overlap(asked, product));
            if (score < 0.5) continue;
            // Same words, another order ("barbed wire from wire", "wire from barbed wire"): the one whose
            // words run as hers do, then the one whose product she named, comes first.
            double rank = score * 10 + 0.4 * inOrder(asked, named) + 0.2 * overlap(asked, product)
                + 0.8 * share(asked, words(r));
            rank += makeable(r, containers, table, benches);
            if (rank > bestRank) {
                bestRank = rank;
                best = new Match(r, score);
            }
        }
        if (best != null && best.score() >= 1.0) return best;
        // Not all her words in any name: the meaning model ("bandage cloth" for a Rag), with the recipe
        // vectors already made in the background (warmMeaning), so only her few words are embedded here.
        MiniLM meaning = BrainLink.meaning();
        float[] q = meaning == null || !meaning.ready() ? null : meaning.vector(words.toLowerCase(Locale.ROOT));
        if (q == null) return best;
        long started = System.nanoTime();
        Match sense = null;
        double senseRank = 0, senseCos = 0;
        for (CraftRecipe r : jobRecipes()) {
            float[] v = meaning.cached(recipeText(r));
            if (v == null) continue;
            double cos = 0;
            for (int j = 0; j < q.length; j++) cos += q[j] * v[j];
            if (cos < MEANING_MIN) continue;
            double rank = cos * 10 + makeable(r, containers, table, benches);
            if (rank > senseRank) {
                senseRank = rank;
                senseCos = cos;
                sense = new Match(r, cos);
            }
        }
        System.out.println("[LLMNPC] job: meaning match for \"" + words + "\": "
            + (sense == null ? "none" : sense.recipe().getName() + String.format(" (%.2f)", senseCos))
            + ", words gave " + (best == null ? "none" : best.recipe().getName() + String.format(" (%.2f)", best.score()))
            + String.format(", %.1f ms", (System.nanoTime() - started) / 1e6));
        if (sense == null) return best;
        return best == null || senseRank > bestRank ? sense : best;
    }

    // Below this the meaning model's pick is too loose to act on (tuned in game, 2026-11-17).
    static final double MEANING_MIN = 0.6;

    /** What the meaning model compares her words with: the recipe's name and what it makes. */
    private static String recipeText(CraftRecipe r) {
        String name = r.getTranslationName(), product = outputName(r);
        String text = name.equalsIgnoreCase(product) ? name : name + ": " + product;
        if (r.requiresSpecificWorkstation()) text += " (at a " + benchName(r) + ")";
        return text.toLowerCase(Locale.ROOT);
    }

    /**
     * Every recipe she can be asked for: by hand, on a table, and at a bench (2026-11-18). Not the buildable
     * ones (her build list does those). Read once: the game's recipes do not change while it runs.
     */
    private static List<CraftRecipe> jobRecipes;

    static List<CraftRecipe> jobRecipes() {
        if (jobRecipes == null) {
            List<CraftRecipe> all = new ArrayList<>();
            for (CraftRecipe r : zombie.scripting.ScriptManager.instance.getAllCraftRecipes()) {
                if (r.isBuildableRecipe()) continue;
                if (r.isInHandCraftCraft() || r.isAnySurfaceCraft() || r.requiresSpecificWorkstation()) all.add(r);
            }
            jobRecipes = all;
        }
        return jobRecipes;
    }

    /** Rank bonus: 2 when she may make it (known, skilled), 3 more when she can make it now where she is;
     * a bench recipe gets 1 when a bench for it is nearby, and is tested at that bench when she is beside it. */
    private double makeable(CraftRecipe r, ArrayList<ItemContainer> containers, IsoObject table, List<Object[]> benches) {
        if (!CraftRecipeManager.isValidRecipeForCharacter(r, her, null, containers)) return 0;
        double bonus = 2;
        Object[] at = null;
        if (r.requiresSpecificWorkstation()) {
            at = benchFor(r, benches);
            if (at == null) return bonus;
            bonus += 1;
            IsoGridSquare sq = ((IsoObject) at[0]).getSquare();
            if (sq == null || sq.DistToProper(her) >= 3f) return bonus;
        }
        // A logic of its own for each: one logic handed recipe after recipe kept what the last one
        // picked, and a recipe she could make lost to one she could not (2026-11-17).
        HandcraftLogic test = new HandcraftLogic(her, at == null ? null : (CraftBench) at[1], at == null ? table : (IsoObject) at[0]);
        test.setContainers(containers);
        test.updateFloorContainer(containers);
        test.setRecipe(r);
        if (test.canPerformCurrentRecipe()) bonus += 3;
        return bonus;
    }

    /** The benches near her, nearest first: {IsoObject, CraftBench}. Same reach as fetching: her building
     * within FETCH_INDOOR_TILES inside, any within FETCH_OUTDOOR_TILES outside; her floor. */
    private List<Object[]> benchesNear() {
        List<Object[]> out = new ArrayList<>();
        List<Double> gaps = new ArrayList<>();
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return out;
        boolean inside = mine.getBuilding() != null;
        int range = inside ? FETCH_INDOOR_TILES : FETCH_OUTDOOR_TILES;
        for (int dx = -range; dx <= range; dx++) {
            for (int dy = -range; dy <= range; dy++) {
                if (dx * dx + dy * dy > range * range) continue;
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null || (inside && sq.getBuilding() != mine.getBuilding())) continue;
                for (int i = 0; i < sq.getObjects().size(); i++) {
                    IsoObject o = sq.getObjects().get(i);
                    CraftBench part = o.getComponent(zombie.entity.ComponentType.CraftBench);
                    if (part == null) continue;
                    double gap = Math.hypot(dx, dy);
                    int at = 0;
                    while (at < gaps.size() && gaps.get(at) <= gap) at++;
                    gaps.add(at, gap);
                    out.add(at, new Object[] {o, part});
                }
            }
        }
        return out;
    }

    private static Object[] benchFor(CraftRecipe r, List<Object[]> benches) {
        for (Object[] b : benches) {
            List<CraftRecipe> offers = ((CraftBench) b[1]).getRecipes();
            if (offers != null && offers.contains(r)) return b;
        }
        return null;
    }

    private static final java.util.Set<String> PLAIN_TAGS = java.util.Set.of("canbedoneindark", "canbedonefromfloor",
        "canbedonewhilewalking", "rightclickonly", "removeresultitems", "cannotberesearched", "canalwaysberesearched",
        "inhandcraft", "anysurfacecraft", "health", "cooking", "packing", "survivalist", "farming", "carpentry", "fishing",
        "trapper", "engineer", "electrical", "welding", "glassmaking", "pottery", "outdoors", "entityrecipe");

    /** The kind of bench a recipe wants, in words, from its tags ("PotteryWheel" -> "pottery wheel"). */
    static String benchName(CraftRecipe r) {
        List<String> names = new ArrayList<>();
        for (String tag : r.getTags()) {
            if (PLAIN_TAGS.contains(tag.toLowerCase(Locale.ROOT))) continue;
            names.add(tag.replace('_', ' ').replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(Locale.ROOT));
            if (names.size() == 3) break;
        }
        return names.isEmpty() ? "workbench" : String.join(" or ", names);
    }

    private static String benchLabel(IsoObject bench, CraftRecipe r) {
        String name = bench.getEntityDisplayName();
        return name == null || name.isBlank() ? benchName(r) : name;
    }

    private static long warmedAt;

    /**
     * Every recipe's text embedded on the meaning model's own low-priority thread once it has loaded, and
     * again if its cache was emptied: recipe matching then never waits on it. Checked every 30 s.
     */
    static void warmMeaning() {
        long now = System.currentTimeMillis();
        if (now - warmedAt < 30_000) return;
        warmedAt = now;
        MiniLM meaning = BrainLink.meaning();
        if (meaning == null || !meaning.ready()) return;
        List<String> texts = new ArrayList<>();
        for (CraftRecipe r : jobRecipes()) texts.add(recipeText(r));
        meaning.prefetch(texts);
    }

    /**
     * Ties between names that fit her words alike go to the recipe whose name, product and inputs hold more of
     * them: "fire the clay bricks" is "Fire 3 Bricks" (it takes Clay Brick (Unfired)), not "Fire Clay Shingle"
     * (2026-11-17).
     */
    private static final java.util.Map<CraftRecipe, java.util.Set<String>> RECIPE_WORDS = new java.util.HashMap<>();

    private static java.util.Set<String> words(CraftRecipe r) {
        return RECIPE_WORDS.computeIfAbsent(r, key -> {
            java.util.Set<String> out = new java.util.HashSet<>(tokens(key.getTranslationName()));
            out.addAll(tokens(outputName(key)));
            for (InputScript input : key.getInputs()) {
                List<Item> possible = input.getPossibleInputItems();
                if (possible == null) continue;
                for (int i = 0; i < Math.min(3, possible.size()); i++) out.addAll(tokens(possible.get(i).getDisplayName()));
            }
            return out;
        });
    }

    private static double share(List<String> asked, java.util.Set<String> words) {
        int hit = 0;
        for (String w : asked) if (words.contains(w)) hit++;
        return asked.isEmpty() ? 0 : (double) hit / asked.size();
    }

    /** Share of the asked words found in a name (plurals folded), shorter names winning ties. */
    private static double overlap(List<String> asked, List<String> name) {
        if (name.isEmpty()) return 0;
        int hit = 0;
        for (String w : asked) if (name.contains(w)) hit++;
        double share = (double) hit / asked.size();
        return share - 0.01 * Math.max(0, name.size() - hit);
    }

    /** Share of her consecutive word pairs that run in the same order in the name (0 when she said one word). */
    static double inOrder(List<String> asked, List<String> name) {
        if (asked.size() < 2) return 0;
        int pairs = 0;
        for (int i = 0; i + 1 < asked.size(); i++) {
            for (int j = 0; j + 1 < name.size(); j++) {
                if (name.get(j).equals(asked.get(i)) && name.get(j + 1).equals(asked.get(i + 1))) {
                    pairs++;
                    break;
                }
            }
        }
        return (double) pairs / (asked.size() - 1);
    }

    private static final java.util.Set<String> COUNT_WORDS = java.util.Set.of("two", "three", "four", "five", "six", "seven",
        "eight", "nine", "ten", "dozen", "couple", "few", "more");
    private static final java.util.Set<String> FILLER = java.util.Set.of("a", "an", "the", "some", "of", "me", "us",
        "few", "couple", "make", "craft", "build", "more", "please", "and", "x");

    // Digits stay (2026-11-16): "9x39mm" and "9x19mm", "Type 3" and "Type 6" were the same words without them,
    // and the first such recipe was picked for any of them.
    static List<String> tokens(String text) {
        List<String> out = new ArrayList<>();
        if (text == null) return out;
        for (String w : text.toLowerCase(Locale.ROOT).split("[^a-z0-9]+")) {
            // A count in her words ("make 2 wooden stakes", 2026-12-13) is the step's count, not part of the name.
            if (w.isEmpty() || FILLER.contains(w) || w.chars().allMatch(Character::isDigit) || COUNT_WORDS.contains(w)) continue;
            if (w.endsWith("ies") && w.length() > 4) w = w.substring(0, w.length() - 3) + "y";
            else if (w.endsWith("ches") || w.endsWith("shes") || w.endsWith("xes")) w = w.substring(0, w.length() - 2);
            else if (w.endsWith("s") && !w.endsWith("ss") && w.length() > 3) w = w.substring(0, w.length() - 1);
            if (w.equals("wooden")) w = "wood";
            w = stem(w);
            out.add(SAME_WORD.getOrDefault(w, w));
        }
        return out;
    }

    // Word endings folded (2026-11-17): "disinfected rag" missed the recipe "Disinfect Rag" and found
    // "Rip Clothing" (it makes a Rag). Both sides are folded alike, so a rough fold is enough.
    static String stem(String w) {
        String s = w;
        if (s.length() > 5 && s.endsWith("ing")) s = s.substring(0, s.length() - 3);
        else if (s.length() > 4 && s.endsWith("ed")) s = s.substring(0, s.length() - 2);
        if (s.length() > 3 && s.endsWith("e")) s = s.substring(0, s.length() - 1);
        int n = s.length();
        if (!s.equals(w) && n > 3 && s.charAt(n - 1) == s.charAt(n - 2) && "aeiouls".indexOf(s.charAt(n - 1)) < 0) {
            s = s.substring(0, n - 1);   // "ripped" -> "rip", "chopping" -> "chop"
        }
        return s;
    }

    // Words the game's names use for one thing ("Rag (Sterilized)" is made by "Disinfect Rag").
    private static final java.util.Map<String, String> SAME_WORD = java.util.Map.of(
        "steriliz", "disinfect", "steril", "disinfect", "sterilis", "disinfect");

    private static String outputName(CraftRecipe r) {
        for (OutputScript out : r.getOutputs()) {
            ArrayList<Item> items = out.getPossibleResultItems();
            // One of many by what goes in ("Open Box (100 Items)": nails from a box of nails, caps from caps): the
            // recipe's own name, not the first on its list ("Capgun Cap" for a box of nails, 2026-11-19).
            if (items != null && items.size() > 1) {
                java.util.Set<String> kinds = new java.util.HashSet<>();
                for (Item item : items) kinds.add(item.getDisplayName());
                if (kinds.size() > 1) return r.getTranslationName();
            }
            if (items != null && !items.isEmpty()) return items.get(0).getDisplayName();
        }
        return r.getTranslationName();
    }

    private static String skillsNeeded(CraftRecipe r) {
        List<String> needs = new ArrayList<>();
        for (int i = 0; i < r.getRequiredSkillCount(); i++) {
            var skill = r.getRequiredSkill(i);
            needs.add(skill.getPerk().getName() + " " + skill.getLevel());
        }
        return String.join(" and ", needs);
    }

    /**
     * The nearest table, counter or other surface the game lets one craft on, within tiles on her floor. The
     * game's own search (findCraftSurface) only looks at the squares right beside her.
     */
    private IsoObject nearestSurface(int tiles) {
        IsoGridSquare mine = her.getCurrentSquare();
        if (mine == null) return null;
        IsoObject best = null;
        double bestGap = Double.MAX_VALUE;
        for (int dx = -tiles; dx <= tiles; dx++) {
            for (int dy = -tiles; dy <= tiles; dy++) {
                IsoGridSquare sq = her.getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null) continue;
                for (int i = 0; i < sq.getObjects().size(); i++) {
                    IsoObject o = sq.getObjects().get(i);
                    // isGenericCraftingSurface, not canUseAs...: that one also wants it right beside her.
                    if (o == surface || !o.isGenericCraftingSurface()) continue;
                    double gap = Math.hypot(dx, dy);
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = o;
                    }
                }
            }
        }
        return best;
    }

    /** The inputs she lacks, by their first possible item's name ("Saw", "2 Log"); none: nothing she carries. */
    private List<String> itemsLacking(CraftRecipe r, ArrayList<ItemContainer> containers) {
        String text = missing(r, containers);
        return text.equals("something it needs") || text.equals("a table or counter right beside you") ? List.of() : List.of(text);
    }

    /** The inputs she lacks, by their first possible item's name ("Saw", "2 Log"). */
    private String missing(CraftRecipe r, ArrayList<ItemContainer> containers) {
        ArrayList<InventoryItem> all = new ArrayList<>();
        CraftRecipeManager.getAllItemsFromContainers(containers, all);
        List<String> lacks = new ArrayList<>();
        for (InputScript input : r.getInputs()) {
            // A liquid it takes (0.3 water in the bowl for fish roe): named, not left out (2026-11-19: "Bowl or Bowl"
            // was all she said when the bowl was empty).
            if (input.getResourceType() == zombie.entity.components.resources.ResourceType.Fluid) {
                boolean got = false;
                for (InventoryItem item : all) {
                    var fluid = item.getFluidContainer();
                    if (fluid != null && fluid.getAmount() >= input.getAmount() && input.isFluidMatch(fluid)) got = true;
                }
                if (!got) {
                    lacks.add(String.format(Locale.ROOT, "%.1f %s (in a bowl, bottle or pot)", (double) input.getAmount(),
                        input.getInputFluidFilterDisplayName()));
                }
                continue;
            }
            List<Item> possible = input.getPossibleInputItems();
            if (possible == null || possible.isEmpty()) continue;
            int have = 0;
            for (InventoryItem item : all) {
                if (CraftRecipeManager.isItemValidForInputScript(input, item, her)) have++;
            }
            int need = input.isTool() || input.isKeep() ? 1 : Math.max(1, input.getIntAmount());
            if (have < need) {
                // Not only the first kind it takes ("Cotton Mini Shorts" for any cotton clothing): the brain
                // took that one as all it needs (2026-11-17).
                lacks.add((need - have > 1 ? (need - have) + " " : "") + inputName(input, possible));
            }
        }
        if (lacks.isEmpty() && r.isAnySurfaceCraft() && new HandcraftLogic(her, null, null).findCraftSurface(her, 2) == null) {
            return "a table or counter right beside you";
        }
        return lacks.isEmpty() ? "something it needs" : String.join(" and ", lacks);
    }

    private static String inputName(InputScript input, List<Item> possible) {
        // Kinds by name ("Bowl or Bowl" was two items both called Bowl).
        List<String> kinds = new ArrayList<>();
        for (Item item : possible) if (!kinds.contains(item.getDisplayName())) kinds.add(item.getDisplayName());
        String name = kinds.get(0);
        if (kinds.size() == 2) name += " or " + kinds.get(1);
        else if (kinds.size() > 2) name += " or one of " + (kinds.size() - 1) + " other kinds";
        if (input.isNotWorn()) name += ", not worn";
        // What it must hold, when the recipe uses a liquid from it (a bowl with 0.3 water for fish roe).
        InputScript inside = input.hasConsumeFromItem() ? input.getConsumeFromItemScript() : null;
        if (inside != null && inside.getResourceType() == zombie.entity.components.resources.ResourceType.Fluid) {
            name += String.format(Locale.ROOT, " holding %.1f %s", (double) inside.getAmount(), inside.getInputFluidFilterDisplayName());
        }
        return name;
    }

    /** "Wheat Seeds x12/Rag" for twelve seeds and a rag, in the order first seen. */
    static String compact(List<String> names) {
        java.util.Map<String, Integer> counts = new java.util.LinkedHashMap<>();
        for (String n : names) counts.merge(n, 1, Integer::sum);
        List<String> out = new ArrayList<>();
        for (var e : counts.entrySet()) out.add(e.getValue() > 1 ? e.getKey() + " x" + e.getValue() : e.getKey());
        return String.join("/", out);
    }

    static String clean(String text) {
        return text == null ? "" : text.replaceAll("[,=;|]", " ").trim();
    }
}
