package llmnpc.brain;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;
import llmnpc.brain.Body.ModuleCall;
import llmnpc.brain.Body.ModuleStatus;
import llmnpc.brain.Conditions.Senses;
import llmnpc.brain.Conditions.Watch;
import llmnpc.brain.Contract.Plan;
import llmnpc.brain.Contract.Step;

/**
 * The phase runner (brain/executor.py). Runs a mission phase by phase on a body. Fast,
 * deterministic, never calls the LLM. Code owns every transition.
 */
public final class Executor {
    public static final int HEARD_KEEP = 40;

    static ModuleCall safeDefault() {
        return new ModuleCall("follow", "player", null, null, null, null);
    }

    public static final class ModuleResult {
        public final int step;
        public final String module;
        public final String target;
        public final String status;   // succeeded | short | failed | interrupted
        /** For "short": the steps after it, which were not started ("" when nothing but going back to him was left). */
        public String left = "";
        /** The step was part of a plan he asked for (Contract.Step.asked). */
        public boolean asked;
        public final String reason;
        public final double durationS;

        public ModuleResult(int step, String module, String target, String status, String reason, double durationS) {
            this.step = step;
            this.module = module;
            this.target = target;
            this.status = status;
            this.reason = reason;
            this.durationS = durationS;
        }

        public Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("v", (long) Contract.VERSION);
            out.put("step", (long) step);
            out.put("module", module);
            out.put("target", target);
            out.put("status", status);
            out.put("reason", reason);
            out.put("duration_s", Py.round(durationS, 2));
            return out;
        }
    }

    private final Body body;
    private final Function<Step, ModuleCall> resolve;
    private final Function<Step, String> interruptReason;
    private final Supplier<Senses> sense;
    private final Consumer<String> speak;
    public List<Step> queue = new ArrayList<>();
    public Step current;
    /** The last step that succeeded, and when: so a reply that was on its way does not start the same work again. */
    public Step lastDone;
    public double lastDoneAt = -1;
    public int stepNumber = -1;
    public double startedAt = 0.0;
    public Plan mission;
    public int phases = 0;
    public Watch until;
    public Watch abort;
    public List<Object[]> heard = new ArrayList<>();
    public final List<String> notes = new ArrayList<>();
    // Her standing order (2026-11-20): the follow, wait or rest she held before a job. When a plan runs out after
    // a job (nothing after it), she goes back to it: following at once, or back to the spot she waited at.
    public static final Set<String> STANDING = Set.of("follow", "wait", "rest");
    static final Set<String> HOLDS_THERE = Set.of("move_to", "move_dir", "get_out", "overlook");   // "then hold there"
    static final double BACK_TILES = 2.5;
    /** A fight phase's "until none are left" cannot come true this long before the first one is seen. */
    static final double FIGHT_WAIT_S = 45.0;
    private boolean phaseSawZombies;
    /** Once they have come, "none are left" has to stay true this long: they come through a door one after another. */
    static final double FIGHT_QUIET_S = 12.0;
    private double quietSince = Double.NaN;
    public Step standing;
    public double[] standingAt;
    public Supplier<double[]> here = () -> null;
    public Function<Step, String[]> act = s -> new String[]{"failed", "nothing does that here"};
    /** What she went back to after the last result, for its report ("you went back to following the player"). */
    public String wentBack = null;
    // Sent ahead while following ("find a way in this house", 2026-12-16): the walk done, she holds there with
    // nothing queued. Once he catches up, or walks on away, she is following again (Brain.rejoin): left idle there,
    // a quiet check-in sent her on to the next house by herself.
    public boolean ahead = false;
    public double aheadGap = 0;
    private Step lastStarted;   // the step before, in this plan

    public Executor(Body body, Function<Step, ModuleCall> resolve, Function<Step, String> interruptReason,
                    Supplier<Senses> sense, Consumer<String> speak) {
        this.body = body;
        this.resolve = resolve;
        this.interruptReason = interruptReason == null ? s -> null : interruptReason;
        this.sense = sense == null ? () -> null : sense;
        this.speak = speak == null ? t -> {} : speak;
    }

    /** What she is doing and what comes next, for his view of her schedule (LLMNPC_Schedule): lines of
     *  "intent=<words>", "step=<n>/<of>", "now=<module>|<target>|<state>|<reason>", "next=<module>|<target>",
     *  "standing=<module>|<target>". */
    public String nowLines() {
        List<String> out = new ArrayList<>();
        if (mission != null && mission.mission) {
            out.add("intent=" + clean(mission.intent));
            out.add("step=" + (stepNumber + 1) + "/" + phases);
        }
        if (current != null) {
            ModuleStatus status = body.moduleStatus();
            out.add("now=" + current.module + "|" + clean(current.target) + "|" + clean(status.state) + "|" + clean(status.reason));
        }
        for (Step s : queue) out.add("next=" + s.module + "|" + clean(s.target));
        if (standing != null) out.add("standing=" + standing.module + "|" + clean(standing.target));
        return String.join("\n", out);
    }

    private static String clean(String text) {
        return text == null ? "" : text.replace("\n", " ").replace("|", "/");
    }

    public String describe(double now) {
        if (current == null) return "none";
        String text = current.describe() + ", running " + Py.f0(now - startedAt) + " s";
        ModuleStatus status = body.moduleStatus();
        if (status.state.equals("running") && !status.reason.isEmpty()) text += " (" + status.reason + ")";
        else if (until != null && isJob(current) && status.state.equals("succeeded")) {
            text += " (finished" + (status.reason.isEmpty() ? "" : ": " + status.reason) + "; now only waiting for that)";
        }
        if (mission == null || !mission.mission) return text;
        String head = !mission.intent.isEmpty() ? "mission '" + mission.intent + "', " : "mission, ";
        String tail = mission.abortIf != null ? "; aborts if " + mission.abortIf.describe() : "";
        return head + "phase " + (stepNumber + 1) + " of " + phases + ": " + text + tail;
    }

    public List<ModuleResult> setPlan(Plan plan, double now) {
        // On her way back to the post she was told to hold, a plan that is that same hold lets her get there first.
        if (current != null && current.back && !queue.isEmpty() && plan.steps.size() == 1
                && plan.steps.get(0).sameWork(queue.get(queue.size() - 1))) {
            Log.info("exec", "keeping the walk back to: " + plan.steps.get(0).describe());
            return new ArrayList<>();
        }
        // Asked again for a job that is already finished: that is a new job, not the one "still running" (2026-12-25).
        boolean over = current != null && isJob(current) && body.moduleStatus().state.equals("succeeded");
        if (!plan.steps.isEmpty() && plan.steps.get(0).sameWork(current) && !over) {
            Log.info("exec", "keeping running step: " + current.describe());
            takeMission(plan, now);
            plan.steps.get(0).asked |= current.asked;   // still the job he asked for, when a quiet check-in repeats it
            current = plan.steps.get(0);
            startedAt = now;
            phaseSawZombies = false;
            quietSince = Double.NaN;
            stepNumber = 0;
            until = current.until != null ? new Watch(current.until) : null;
            queue = new ArrayList<>(plan.steps.subList(1, plan.steps.size()));
            return new ArrayList<>();
        }
        takeMission(plan, now);
        queue = new ArrayList<>(plan.steps);
        current = null;
        lastStarted = null;
        stepNumber = -1;
        return startNext(now);
    }

    private void takeMission(Plan plan, double now) {
        mission = plan;
        phases = plan.steps.size();
        abort = plan.abortIf != null ? new Watch(plan.abortIf) : null;
        heard = new ArrayList<>();
        if (plan.mission) {
            List<String> parts = new ArrayList<>();
            for (Step s : plan.steps) parts.add(s.describe());
            Log.info("exec", "mission: " + (plan.intent.isEmpty() ? "-" : plan.intent) + " | " + String.join(" -> ", parts));
        }
    }

    public List<ModuleResult> appendPlan(Plan plan, double now) {
        List<Step> steps = plan.steps;
        if (!steps.isEmpty() && steps.get(0).sameWork(current)) steps = steps.subList(1, steps.size());
        queue = new ArrayList<>(steps);
        phases = stepNumber + 1 + queue.size();
        return current != null ? new ArrayList<>() : startNext(now);
    }

    public void clear() {
        queue.clear();
        current = null;
        mission = null;
        until = null;
        abort = null;
    }

    /** The words a running watch waits to hear from the player. */
    private Set<String> listening() {
        Set<String> listening = new LinkedHashSet<>();
        if (until != null) listening.addAll(until.listensFor());
        if (abort != null) listening.addAll(abort.listensFor());
        return listening;
    }

    /**
     * A player line: the trigger word, when a watch listens for it and the line is that word and nothing else, her
     * name aside ("go", "Amy, go!", "go go go"). Only then is it heard as the signal. A line that merely has the word
     * in it is not: told to hold fire until "go", she opened fire on "don't go", "should I go?" and "I need to go
     * home first", and on his next order, which named the word again (in game, 2026-12-16). Such a line goes to her
     * like any other, with mentioned() to tell her of it; she gives the signal herself when he means it (signal()).
     */
    public String hear(String text, double now, Collection<String> names) {
        List<String> words = new ArrayList<>(Conditions.wordsOf(text));
        words.removeAll(names);
        Set<String> listening = listening();
        if (words.isEmpty() || !listening.contains(words.get(0))) return null;
        for (String w : words) if (!w.equals(words.get(0))) return null;
        signal(words.get(0), now);
        return words.get(0);
    }

    /** The word a watch waits for that this line has in it, or null. */
    public String mentioned(String text) {
        Set<String> listening = listening();
        for (String w : Conditions.wordsOf(text)) if (listening.contains(w)) return w;
        return null;
    }

    /** The player's word, taken as given: by hear(), or by her own reading of a longer line. False when no watch waits for it. */
    public boolean signal(String word, double now) {
        if (!listening().contains(word)) return false;
        List<Object[]> all = new ArrayList<>(heard);
        all.add(new Object[]{now, word});
        heard = all.size() > HEARD_KEEP ? new ArrayList<>(all.subList(all.size() - HEARD_KEEP, all.size())) : all;
        return true;
    }

    private List<ModuleResult> startNext(double now) {
        List<ModuleResult> results = new ArrayList<>();
        while (!queue.isEmpty()) {
            Step step = queue.remove(0);
            // A plan of a job that ends on the same hold she was told before ("take it, then wait"): that is
            // the hold she had, at the spot she had it, not a new one wherever the job ended.
            if (STANDING.contains(step.module) && !step.back && standing != null && step.sameWork(standing)
                    && lastStarted != null && isJob(lastStarted)) {
                step.back = true;
                double[] at = here.get();
                if (!step.module.equals("follow") && standingAt != null && at != null && far(at, standingAt)) {
                    queue.add(0, step);
                    phases++;
                    step = new Step("move_to");
                    step.back = true;
                    step.backTo = standingAt.clone();
                }
            }
            lastStarted = step;
            ahead = false;
            stepNumber++;
            current = step;
            startedAt = now;
            phaseSawZombies = false;
            quietSince = Double.NaN;
            until = step.until != null ? new Watch(step.until) : null;
            if (!step.onEnterSay.isEmpty()) speak.accept(step.onEnterSay);
            if (Contract.RUNNER_ACTIONS.contains(step.module)) {
                if (step.module.equals("say")) {
                    speak.accept((String) step.params.get("text"));
                    results.add(finish("succeeded", "said", now));
                } else {
                    // Done on the spot, by the brain's own hand (mark_map): {"succeeded" or "failed", what happened}.
                    String[] did = act.apply(step);
                    results.add(finish(did[0], did[1], now));
                }
                continue;
            }
            ModuleCall call = step.backTo != null
                ? new ModuleCall("move_to", "spot", step.backTo[0], step.backTo[1], step.backTo[2], new LinkedHashMap<>())
                : resolve.apply(step);
            if (call == null) {
                results.add(finish("failed", "target gone", now));
                queue.clear();
                body.start(new ModuleCall("wait"));
                break;
            }
            if (!step.rules.isEmpty() && !call.params.containsKey("rules")) {
                Map<String, Object> params = new LinkedHashMap<>(call.params);
                params.put("rules", new ArrayList<>(step.rules));
                call.params = params;
            }
            // A fight phase that lasts until something waits for them where she stands when none is in sight,
            // rather than ending at once ("when the door opens, shoot what comes out": it opens before any is in view).
            if (step.module.equals("fight") && step.until != null) {
                Map<String, Object> params = new LinkedHashMap<>(call.params);
                List<Object> rules = new ArrayList<>();
                if (params.get("rules") instanceof List<?> given) rules.addAll(given);
                rules.add("guard");
                params.put("rules", rules);
                call.params = params;
            }
            Log.info("exec", "step start: " + step.describe());
            if (STANDING.contains(step.module) && !step.back) {
                standing = new Step(step.module, step.target, new LinkedHashMap<>(step.params), null);
                standingAt = here.get();
            }
            body.start(call);
            break;
        }
        return results;
    }

    public Double progress() {
        if (current == null || !queue.isEmpty() || !Contract.MODULES.get(current.module).work || current.until != null) {
            return null;
        }
        return body.moduleStatus().progress;
    }

    private Senses senses(double now, String state) {
        Senses s = sense.get();
        if (s == null) s = new Senses();
        s.now = now;
        s.phaseStarted = startedAt;
        s.moduleState = state;
        s.heard = heard;
        s.doorAt = spot -> body.doorOpen(spot[0], spot[1], spot[2]);
        return s;
    }

    public List<ModuleResult> update(double now) {
        wentBack = null;
        if (current == null) return new ArrayList<>();
        String reason = interruptReason.apply(current);
        ModuleStatus status = body.moduleStatus();
        Senses s = senses(now, status.state);
        if ((reason == null || reason.isEmpty()) && abort != null && Boolean.TRUE.equals(abort.check(s))) {
            reason = mission.abortIf.describe();
        }
        if (reason != null && !reason.isEmpty()) {
            String intent = mission != null && !mission.intent.isEmpty() ? "mission '" + mission.intent + "' " : "";
            ModuleResult result = finish("interrupted", intent + "aborted: " + reason, now);
            queue.clear();
            mission = null;
            until = null;
            abort = null;
            body.start(safeDefault());
            List<ModuleResult> out = new ArrayList<>();
            out.add(result);
            return out;
        }
        if (until != null && !countReached(status)) return updateUntil(now, status, s);
        List<ModuleResult> out = new ArrayList<>();
        if (status.state.equals("running")) {
            if (Contract.MODULES.get(current.module).openEnded && !queue.isEmpty()) {
                out.add(finish("succeeded", "issued", now));
                out.addAll(startNext(now));
            }
            return out;
        }
        if (status.state.equals("succeeded")) {
            Step done = current;
            // He woke her: the sleep or rest still in her plan is off (2026-11-21: "Wake Amy up" ended her drink
            // step and the plan's next step put her back in bed).
            if (body.wokenByPlayer()) queue.removeIf(q -> q.module.equals("sleep") || q.module.equals("rest"));
            if (status.partial) {
                // Less than the number asked (2026-12-17: one tree of "two, and only if you got both, saw the
                // logs": she sawed anyway and said nothing). What follows may have counted on all of it: it is not
                // started, and her brain is told what was left, to tell him and to go on or not.
                List<String> left = new ArrayList<>();
                for (Step q : queue) if (!STANDING.contains(q.module)) left.add(q.describe());
                queue.clear();
                ModuleResult result = finish("short", status.reason, now);
                result.left = String.join(" -> ", left);
                out.add(result);
                goBack(done, now);
                return out;
            }
            out.add(finish("succeeded", status.reason, now));
            out.addAll(startNext(now));
            if (current == null) goBack(done, now);
            if (current == null && HOLDS_THERE.contains(done.module) && !done.back && standing != null
                    && standing.module.equals("follow")) {
                ahead = true;
                aheadGap = -1;
            }
            return out;
        }
        queue.clear();
        Step failed = current;
        out.add(finish("failed", status.reason, now));
        goBack(failed, now);
        return out;
    }

    /**
     * A job with a number to reach ("fish ten, until I say stop") is over when it is done, whichever comes first.
     * It used to go on "running" with nothing left to do (2026-12-25: "I'm at it", standing still). A job without a
     * number (generator on until he says off) still waits for its condition.
     */
    private boolean countReached(ModuleStatus status) {
        return status.state.equals("succeeded") && isJob(current) && current.params.containsKey("count");
    }

    private List<ModuleResult> updateUntil(double now, ModuleStatus status, Senses s) {
        List<ModuleResult> out = new ArrayList<>();
        if (status.state.equals("failed")) {
            queue.clear();
            out.add(finish("failed", status.reason, now));
            return out;
        }
        Boolean verdict = until.check(s);
        phaseSawZombies |= s.unlocatedZombies > 0 || (s.zombies != null && !s.zombies.isEmpty());
        // "Until none are left" on a fight phase means the fighting is over, not that it has not begun: the door
        // opens, and for a few seconds none has come through it yet.
        if (Boolean.TRUE.equals(verdict) && current.module.equals("fight") && countsZombies(current.until)) {
            if (!phaseSawZombies) {
                if (now - startedAt < FIGHT_WAIT_S) verdict = false;
            } else {
                if (Double.isNaN(quietSince)) quietSince = now;
                if (now - quietSince < FIGHT_QUIET_S) verdict = false;
            }
        } else {
            quietSince = Double.NaN;
        }
        if (Boolean.TRUE.equals(verdict)) {
            Step step = current;
            if (!step.onExitSay.isEmpty()) speak.accept(step.onExitSay);
            out.add(finish("succeeded", "until " + step.until.describe(), now));
            out.addAll(startNext(now));
            if (current == null && !Contract.MODULES.get(step.module).openEnded) body.start(new ModuleCall("wait"));
            return out;
        }
        if (verdict == null && until.unknownTooLong(now)) {
            notes.add("you cannot tell whether " + current.until.describe() + "; ask the player to tell you");
        }
        return out;
    }

    /**
     * The plan ran out after this step: back to her standing order. A walk ("then hold there") or a step of
     * the standing kind itself is a new place to hold, not a job: nothing to go back to.
     */
    static boolean isJob(Step s) {
        return !STANDING.contains(s.module) && !HOLDS_THERE.contains(s.module) && !Contract.RUNNER_ACTIONS.contains(s.module)
            && !s.back;
    }

    static boolean far(double[] at, double[] spot) {
        return Math.hypot(at[0] - spot[0], at[1] - spot[1]) > BACK_TILES || Math.floor(at[2]) != Math.floor(spot[2]);
    }

    static final double WOKE_NEAR_TILES = 20.0;

    /** He is in sight and close (after her sleep: someone there to follow). */
    private boolean heIsNear(double[] at) {
        Senses s = sense.get();
        if (s == null || s.player == null || at == null) return false;
        return Math.hypot(s.player[0] - at[0], s.player[1] - at[1]) <= WOKE_NEAR_TILES;
    }

    void goBack(Step last, double now) {
        if (last == null || standing == null || !isJob(last)) return;
        double[] at = here.get();
        if (last.module.equals("sleep") && standing.module.equals("follow") && !heIsNear(at)) {
            // Up again after going to bed by herself (2026-12-29: woken at home, the standing follow sent her out after
            // his car, long gone): he is not here to follow, so she stays where she is.
            Log.info("exec", "awake and he is not near: she stays instead of following");
            standing = new Step("wait");
            standingAt = at == null ? null : at.clone();
        }
        Step stance = new Step(standing.module, standing.target, new LinkedHashMap<>(standing.params), null);
        stance.back = true;
        List<Step> steps = new ArrayList<>();
        if (!stance.module.equals("follow") && standingAt != null && at != null && far(at, standingAt)) {
            Step walk = new Step("move_to");
            walk.back = true;
            walk.backTo = standingAt.clone();
            steps.add(walk);
        }
        steps.add(stance);
        String verb = stance.module.equals("rest") ? "rest" : "wait";
        wentBack = stance.module.equals("follow") ? "you went back to following the player"
            : steps.size() > 1 ? "you are walking back to where you were told to " + verb
            : "you went back to " + (verb.equals("rest") ? "resting" : "waiting") + " here";
        Log.info("exec", "back to the standing order: " + standing.describe());
        queue = steps;
        phases = stepNumber + 1 + queue.size();
        startNext(now);
    }

    /** Back to following after a walk ahead (see ahead). */
    public void rejoin(double now, String why) {
        if (!ahead || current != null || standing == null) return;
        ahead = false;
        Step stance = new Step(standing.module, standing.target, new LinkedHashMap<>(standing.params), null);
        stance.back = true;
        Log.info("exec", "back to following after the walk ahead: " + why);
        queue = new ArrayList<>(List.of(stance));
        phases = stepNumber + 1 + queue.size();
        startNext(now);
    }

    private static boolean countsZombies(Conditions.Cond cond) {
        for (Conditions.Leaf leaf : Conditions.leaves(cond)) {
            if (leaf.spec.name().startsWith("zombies_")) return true;
        }
        return false;
    }

    private ModuleResult finish(String status, String reason, double now) {
        Step step = current;
        double duration = now - startedAt;
        Log.info("exec", "step " + status + ": " + step.describe() + " (" + reason + ", " + Py.f(duration, 1) + " s)");
        current = null;
        until = null;
        if (status.equals("succeeded") || status.equals("short")) {
            lastDone = step;
            lastDoneAt = now;
        }
        ModuleResult result = new ModuleResult(stepNumber, step.module, step.target, status, reason, duration);
        result.asked = step.asked;
        return result;
    }
}
