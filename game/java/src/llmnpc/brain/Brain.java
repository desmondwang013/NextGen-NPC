package llmnpc.brain;

import java.io.File;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.regex.Pattern;
import llmnpc.brain.Body.Chat;
import llmnpc.brain.Body.Snapshot;
import llmnpc.brain.Contract.Plan;
import llmnpc.brain.Contract.Step;
import llmnpc.brain.Executor.ModuleResult;
import llmnpc.brain.Interpreter.WorldEvent;
import llmnpc.brain.Narrator.Profile;
import llmnpc.brain.gen.TxtWords;

/** The decision loop (brain/brain.py). The body keeps running its step while the LLM thinks. */
public final class Brain {
    public static final double EVENT_DEBOUNCE_S = 1.0, STALE_GAME_S = 3.0, EARLY_REQUEST_AT = 0.8, LLM_RETRY_DELAY_S = 2.0,
        SAY_COOLDOWN_S = 8.0, SPOKEN_WORDS_PER_S = 5.0, ORDER_HOLD_S = 20.0, REPEAT_WINDOW_S = 10.0, REPEAT_SIMILARITY = 0.6,
        QUICK_LINE_AFTER_S = 1.0, SEARCH_REPORT_S = 120.0, THINKING_AFTER_S = 4.0;
    // A "Hmm..." while a slow reply is on its way, at most this often (2026-12-14: 8 of 22 replies took over 2.2 s
    // and "Hmm", "One sec" came too often; the model was not dropping, only slow at times).
    static final double THINKING_GAP_S = 90.0;
    double thoughtAloudAt = Double.NEGATIVE_INFINITY;
    public static final int LLM_RETRIES = 2, HEALTH_EVERY = 20, MAX_REJECTIONS_TOLD = 3;
    static final Set<String> WORK_STEPS = Set.of("loot_container", "pick_up", "move_to", "move_dir", "overlook", "heal", "fight", "flee");
    static final double JOURNAL_ASKED_S = 120.0;
    String lastJobEnded = "";
    double lastJobEndedAt = -1;
    static final Set<String> DAY_SKIPS = Set.of("follow", "wait", "rest", "move_dir", "equip", "say", "get_out");
    static final Set<String> RETRY_TOO = Set.of("give", "take", "equip", "get_in", "force_open", "eat", "drink", "wash");
    // Jobs: when one finishes and her plan goes on (to follow him), she still hears what it came to. Without it a
    // quiet check-in saw only his request and her follow step, and she started the finished job again (siphoning,
    // herding, 2026-11-25).
    static final Set<String> JOB_STEPS = Set.of("craft", "cook", "forage", "build", "barricade", "chop_trees", "scrap_furniture", "take_furniture",
        "fill_water", "read", "fish", "garden", "trap", "tend_animals", "herd_animals", "slaughter_animals", "haul", "fuel", "drop", "generator", "lights", "journal", "repair", "clean", "unbarricade", "media");
    static final Pattern CLAIMS_TO_REMEMBER = Pattern.compile(
        "\\b(i'll|i will|i'm going to) remember\\b|\\bi'll keep that in mind\\b", Pattern.CASE_INSENSITIVE);
    static final Set<String> DANGER_LINES = Set.of("npc_hurt", "player_hurt", "threat_new", "reflex_fired");
    // In a fight already, another reflex or new-threat comment waits this long after her last danger
    // line: eight "still swamped!" lines in 70 s (2026-11-14). The first warning is never held back.
    static final double FIGHT_COMMENT_S = 25.0;
    static final double DANGER_GAP_S = 6.0;
    static final java.util.regex.Pattern POINTING_WORDS = java.util.regex.Pattern.compile(
        "(?i)\\b(this|that|these|those|here|there|it|one|ones)\\b");
    private double lastDanger = -1e9;
    // Repeat brake (2026-11-14: a drink that could not work failed eleven times in 30 s, each with a new
    // "still parched" line): a step that failed twice in FAILED_AGAIN_S, with her not moved since, is
    // not run a third time unless the player asks; she is told once, and the repeated failure is not
    // talked about again.
    static final double FAILED_AGAIN_S = 90.0, FAILED_MOVED_TILES = 4.0;
    private final Map<String, double[]> failedSteps = new HashMap<>();   // "drink()" -> {count, at, x, y}
    private final Map<String, String> failedPlace = new HashMap<>();     // "drink()" -> where she was (snap.place)
    private int lastFailCount;

    // A story moment is answered like his words (2026-11-29): he just did it and waits on her (his name in the choice
    // window right after he brought her price went unanswered, held by the line before).
    static final java.util.regex.Pattern POOR_WORK = java.util.regex.Pattern.compile("badly made|so-so work|\\(burnt: ");
    static final Set<String> ANSWER_LINES = Set.of("player_spoke", "search_done", "own_work", "step_blocked", "step_failed", "step_short", "step_interrupted",
        "condition_unknown", "story", "pack");
    private String shortLeft = "";                // the steps a short step left unstarted, for the note of that turn
    static final Map<String, Double> REMARK_GAPS = new LinkedHashMap<>();
    static final Map<String, Integer> REMEMBER_IMPORTANCE = Map.of("home", 4, "promise", 3, "asked", 3, "fact", 2);
    static final Pattern FOLLOW_UP = Pattern.compile("\\b(it|its|they|them|those|these|that one|this one|the one|ones?)\\b",
        Pattern.CASE_INSENSITIVE);
    static final Set<String> MISSION_REPLANS = Set.of("player_spoke", "step_failed", "step_short", "step_interrupted", "condition_unknown");

    static {
        REMARK_GAPS.put("quiet", null);
        REMARK_GAPS.put("normal", 90.0);
        REMARK_GAPS.put("chatty", SAY_COOLDOWN_S);
    }

    public static String rejectionNote(List<String> rejections, boolean whole) {
        String reasons = String.join("; ", rejections.subList(0, Math.min(MAX_REJECTIONS_TOLD, rejections.size())));
        if (reasons.isEmpty()) reasons = "no usable reply";
        if (whole) {
            return "your last reply was rejected (" + reasons + "), so you are following the player for now. "
                + "Reply again for the same request, using only the steps, conditions, rules and anchors you were given";
        }
        return "part of your last reply was dropped (" + reasons + "), so that step did not happen and will not: use only what "
            + "you were given. If another step does what he asked, use it; if none does, tell him you cannot do it and "
            + "why. Never say a thing is done, picked up or handled when its step was dropped";
    }

    static String reasonKind(String why) {
        for (String kind : new String[]{"broken JSON", "unknown condition", "unknown module", "unknown rule", "unknown handle",
            "unknown place", "not available yet", "bad condition", "bad interrupt", "cannot keep the rule", "target gone",
            "not allowed", "at most", "needs a target", "out of range"}) {
            if (why.contains(kind)) return kind;
        }
        List<String> parts = Py.split(why, ":");
        return Py.cut(Py.strip(parts.get(parts.size() - 1)), 40);
    }

    static final class Decision {
        int generation;
        String trigger, text, error;
        double latencyS;
        int promptChars;
        Long promptTokens, completionTokens, cachedTokens;
        Double heardAt, cost;
        int attempt;
        List<String> events = new ArrayList<>();
        int callId;
    }

    public final Body body;
    public final Llm.Client llm;
    final DecisionLog log;
    final Profile profile;
    public final String system;
    final double heartbeatS;
    Double remarkGap;
    double lastRemark = Double.NEGATIVE_INFINITY;
    double lastChatInvite = Double.NEGATIVE_INFINITY;   // the last quiet moment she was asked to pass the time
    String lastReflex = "";
    double answeredAt = -1.0;
    final DoubleSupplier clock;
    final Consumer<Runnable> dispatch;
    public final Memory memory;
    public final Interpreter interp;
    final File anchorsDir;
    final Voice.History voiceHistory;
    public Life life;   // what she has said about her own life in this world (set by the link; none in replays)
    final Episodes episodes;
    public final Library library;
    int lookupsLeft = 0;
    List<String> heardReference = new ArrayList<>();
    String lastTopic = "";
    public final Executor executor;
    final Deque<String> conversation = new ArrayDeque<>();
    volatile boolean playerFemale = false;   // the player's sex, for her prompts (Pronouns)
    List<String> events = new ArrayList<>();
    String playerName = "Player";
    public Snapshot snap;
    final ConcurrentLinkedQueue<Decision> results = new ConcurrentLinkedQueue<>();
    int generation = 0;
    int inFlight = 0;
    String pendingTrigger;
    double pendingSince = 0.0;
    Double heardAt;
    Double lastHeardAt;
    String lastLeftCooking = "";
    String bubbled = "";   // the last line sent over her head
    double bubbledAt;
    String lastHeardText = "";
    // Holding back (2026-12-14): "stop fighting", "let's go", "run" while the dead are about; and asking her to fight.
    static final Pattern NO_FIGHT = Pattern.compile("(?i)\\b(stop fighting|don'?t fight|quit fighting|no fighting|stop it|"
        + "leave (it|them|him|that)|forget (it|them|him|that))\\b");
    static final Pattern COME_AWAY = Pattern.compile("(?i)\\b(let'?s go|lets go+|come on|run|move|go go|get out|retreat|"
        + "follow|with me|this way|over here|come here|hurry|fall back|back off)\\b");
    static final Pattern FIGHT_ASKED = Pattern.compile("(?i)\\b(fight|kill|attack|shoot|hit|smash|stab|take (it|him|them|that one|"
        + "those) (out|down)|get (it|him|them|that one)|deal with|clear (it|them|the)|help me)\\b");
    static final Set<String> AWAY_STEPS = Set.of("follow", "flee", "move_to", "wait", "get_in");
    double lastCall;
    long lastTick = -1;
    double tickChangedAt;
    boolean gameStale = false;
    boolean announcedNoBody = false;
    static final double HOLD_CHAT_S = 30.0;
    final List<Object[]> heldChat = new ArrayList<>();
    Step askedEarlyFor;
    double lastSaid = -SAY_COOLDOWN_S;
    Object[] retry;   // due, trigger, attempt
    final boolean streams;
    final ConcurrentLinkedQueue<Object[]> partials = new ConcurrentLinkedQueue<>();
    int callId = 0;
    int speakingCall = 0;
    int facedCall = 0;      // the call whose face was already shown while it streamed
    String spokenText = "";
    String speechTarget = "";
    double speechNextWordAt = 0.0;
    double speechStartedAt = -1.0;
    final Needs.QuickLines quickLines = new Needs.QuickLines(null);
    Double quickLineDue;
    Object[] lastOrder = {-REPEAT_WINDOW_S, ""};
    final Map<String, Integer> health = new LinkedHashMap<>();
    final Map<String, Integer> rejectionReasons = new LinkedHashMap<>();
    final Deque<String> recentLines = new ArrayDeque<>();
    boolean insisting = false;
    final String npcName;
    // When he called her name or checked on her lately (Voice.isCallOnly): said again and again, her update says so.
    final Deque<Double> callsAt = new ArrayDeque<>();
    static final double CALLS_WINDOW_S = 90.0;
    // Her answer to such a call is under way: its "I'm here." sentence is dropped (Voice.dropHere).
    volatile boolean answeringCall = false;

    public Brain(Body body, Llm.Client llm, DecisionLog log, Profile profile, String npcName, double heartbeatS,
                 DoubleSupplier clock, Consumer<Runnable> dispatch, Memory memory, File anchorsDir, boolean libraryOn,
                 Search.Embedder embedder, String talkativeness) {
        this.body = body;
        this.llm = llm;
        this.log = log;
        this.profile = profile;
        this.system = Narrator.systemPrompt(npcName, profile, body.modules(), body.locatesZombies(), body.rules());
        this.npcName = npcName == null ? "" : npcName;
        this.heartbeatS = heartbeatS;
        if (!REMARK_GAPS.containsKey(talkativeness)) throw new IllegalArgumentException("talkativeness must be quiet, normal or chatty");
        this.remarkGap = REMARK_GAPS.get(talkativeness);
        this.talkSetting = talkativeness;
        this.clock = clock;
        this.dispatch = dispatch != null ? dispatch : Brain::runInThread;
        this.memory = memory != null ? memory : new Memory();
        this.interp = new Interpreter(profile.label, body.modules(), body.locatesZombies(), body.rules());
        this.anchorsDir = anchorsDir;
        // her long lines across every game (Voice.History), beside the logs
        this.voiceHistory = new Voice.History(anchorsDir == null ? null : new File(anchorsDir.getParentFile(), "spoken.txt"));
        this.episodes = new Episodes(this.memory);
        this.episodes.handleOf = key -> interp.registry.byKey.get(key);
        this.library = libraryOn ? new Library(interp.registry, interp.anchors, this.memory, embedder) : null;
        this.executor = new Executor(body, interp::resolve, interp::interruptReason, interp::senses, this::missionLine);
        executor.here = () -> snap == null ? null : new double[]{snap.x, snap.y, snap.z};
        executor.act = this::act;
        this.lastCall = clock.getAsDouble();
        this.tickChangedAt = clock.getAsDouble();
        this.streams = !(llm instanceof Llm.Stub);
        for (String k : new String[]{"decisions", "clean", "partly_rejected", "fallback", "llm_error"}) health.put(k, 0);
    }

    /** How much she talks, changed in play (her chat window): quiet, normal or chatty. */
    public void setTalkativeness(String name) {
        if (REMARK_GAPS.containsKey(name)) {
            remarkGap = REMARK_GAPS.get(name);
            talkSetting = name;
        }
    }

    static void runInThread(Runnable work) {
        Thread t = new Thread(work, "llmnpc-brain-call");
        t.setDaemon(true);
        t.start();
    }

    double now() {
        return clock.getAsDouble();
    }

    /** One loop pass. Must stay fast: no network here. */
    /** Tests only (BrainLink.freshTalk): set from the game's thread, taken up at her next step. */
    public volatile boolean testFresh;

    public void step() {
        double now = now();
        if (testFresh) {
            // One staged scene must not answer the one before it ("I told you, there aren't any trees here").
            testFresh = false;
            conversation.clear();
            recentLines.clear();
            events.clear();
            failedSteps.clear();
            memory.shortTerm = new ArrayList<>();
            // Her log of the day too: a retake was answered with "I hooked it up a minute ago" (2026-12-23).
            memory.today.clear();
            memory.heToday.clear();
            if (library != null) library.events = new ArrayList<>();
            lastJobEnded = "";
            Log.info("brain", "test: her recent talk, events and failed steps cleared");
        }
        Snapshot s = body.poll();
        if (s != null) {
            watchGame(s, now);
            // Her places and memory load even while she is down: a save loaded with her down left
            // "home" unknown until she was up (2026-11-15), and the bridge asked for it then.
            if (!gameStale && s.alive && !s.save.isEmpty() && anchorsDir != null) {
                String name = workingName(s.save);
                File anchorsFile = new File(anchorsDir, name + ".json");
                File memoryFile = new File(new File(anchorsDir.getParentFile(), "memory"), name + ".json");
                if (!name.equals(adoptedFor)) {
                    adoptedFor = name;
                    adoptWorldCopy(memoryFile, anchorsFile);
                    choresChecked = false;   // a world just loaded: its own saved chores
                }
                interp.anchors.use(anchorsFile);
                memory.use(memoryFile);
                memory.claimWorld(worldId);
                memory.setPlayer(s.playerName);
            }
            if (!gameStale && s.alive && !s.isDown()) {
                snap = s;
                playerFemale = s.playerFemale;
                hearCameTo(s.cameTo);
                hearLeftCooking(s.leftCooking);
                hearStory(s.story);
                hearPack(s.packEvent);
                // HOME before her chores resume (2026-12-14: on loading, her chores failed "no HOME yet" and she
                // asked him which way home was).
                home = interp.anchors.get("HOME");
                resumeChores(s);
                hearHome(s);
                home = interp.anchors.get("HOME");
                hearGesture(s.gesture);
                hearRestAsk(s.restAsk);
                hearTired(s);
                hearHim(s, now);
                hearJournal(s.journal);
                hearBuild(s.build);
                hearExchanges(s.exchanges, now);
                hearSeen(s.seen, now);
                memory.habits = s.habits == null ? "" : s.habits;
                interp.herdStepRunning = executor.current != null && (executor.current.module.equals("herd_animals")
                    || executor.current.module.equals("slaughter_animals") || executor.current.module.equals("trap"));
                for (WorldEvent e : interp.observe(s, now)) addEvent(e.text(), s.asleep ? "asleep" : e.trigger());
                noteCareAsleep(s);
                episodes.observe(s, now);
                // Her "today" turns at midnight, not at the hour the world began (2026-12-11: it emptied at 7 AM).
                if (s.day >= 0) memory.setDay((long) s.day);
                else if (s.worldHours >= 0) memory.setDay((long) Math.floor(s.worldHours / 24));
                report(executor.update(now));
                rejoin(s, now);
                nowLines = executor.nowLines();
                if (!lastReflex.isEmpty() && s.reflex.isEmpty() && executor.current == null) {
                    addEvent("you are done defending yourself and have nothing to do now", "reflex_over");
                }
                lastReflex = s.reflex;
                for (String note : new ArrayList<>(executor.notes)) addEvent(note, "condition_unknown");
                executor.notes.clear();
                String bodyNote = body.takeNote();
                if (bodyNote != null) addEvent(bodyNote, "step_blocked");
                maybeAskEarly();
            }
        }
        // A line said while she is not in the world yet (just after a load her body comes a moment later, or her
        // spot is still loading) waits for her a little: the first line after a load went unheard, and unlogged
        // (2026-11-26).
        for (Chat chat : body.pollChat()) {
            if (announcedNoBody || snap == null) {
                heldChat.add(new Object[]{chat, now});
                Log.info("brain", "heard while she is not in the world yet, held: " + chat.text());
            } else {
                onPlayerSpoke(chat.speaker(), chat.text(), now, chat.pointing());
            }
        }
        if (!heldChat.isEmpty() && !announcedNoBody && snap != null) {
            for (Object[] held : heldChat) {
                Chat chat = (Chat) held[0];
                if (now - (double) held[1] <= HOLD_CHAT_S) onPlayerSpoke(chat.speaker(), chat.text(), now, chat.pointing());
                else Log.info("brain", "not heard, she was away too long: " + chat.text());
            }
            heldChat.clear();
        }
        showPartialSpeech(now);
        maybeQuickLine(now);
        Decision d;
        while ((d = results.poll()) != null) onDecision(d);
        memory.expire(now);
        maybeCompact();
        maybeDescribeTalk(now);
        maybePrefetch(now);
        maybeCall(now);
    }

    double prefetchedAt = Double.NEGATIVE_INFINITY;

    /** Every few seconds, the library's entries go to the meaning model to be embedded ahead of need. */
    void maybePrefetch(double now) {
        if (library == null || snap == null || !(library.embedder instanceof MiniLM model) || !model.ready()
                || now - prefetchedAt < 3.0) {
            return;
        }
        prefetchedAt = now;
        List<String> texts = new ArrayList<>();
        for (Library.Entry e : library.entries(snap, now)) texts.add(e.text());
        model.prefetch(texts);
    }

    void watchGame(Snapshot s, double now) {
        if (s.tick != lastTick) {
            lastTick = s.tick;
            tickChangedAt = now;
        }
        boolean stale = now - tickChangedAt > STALE_GAME_S;
        if (stale != gameStale) {
            gameStale = stale;
            Log.info("brain", "game " + (stale ? "paused or closed" : "running again"));
        }
        boolean out = !s.alive || s.isDown();
        if (out && !announcedNoBody) {
            Log.warn("brain", s.alive ? "she is unconscious (" + s.down + "): no decisions" : "no companion body in the world");
            stopDeciding();
        }
        announcedNoBody = out;
    }

    String lastCameTo = "";
    String lastStory = "";
    String storyKind = "";   // the latest story moment's kind ("called", "named" ...)
    long careSeen = -1;
    boolean wasAsleep;
    final List<String> bandagedAsleep = new ArrayList<>();

    /**
     * Asleep, what happens around her does not call her brain (the events go in as "asleep"), and the
     * player's bandaging is kept for when she wakes (2026-11-16: she reacted to each bandage in bed).
     */
    void noteCareAsleep(Snapshot s) {
        boolean first = careSeen < 0;   // rows already there when the brain started are old news
        long newest = Math.max(careSeen, 0);
        for (Object[] row : s.care) {
            long number = ((Number) row[0]).longValue();
            if (number <= careSeen) continue;
            newest = Math.max(newest, number);
            if (!first && s.asleep && "player".equals(row[1]) && "her".equals(row[2])) {
                bandagedAsleep.add(((String) row[3]).replace("_", " ").toLowerCase());
            }
        }
        careSeen = newest;
        if (wasAsleep && !s.asleep && !bandagedAsleep.isEmpty()) {
            addEvent("while you slept, the player bandaged your " + String.join(", ", bandagedAsleep), "told");
            bandagedAsleep.clear();
        }
        wasAsleep = s.asleep;
    }

    String lastGesture = "";

    /** His shout (Q) or a gesture from the emote wheel, when she noticed it (LLMNPC_Story.gesture, 2026-11-28). */
    void hearGesture(String gesture) {
        if (gesture == null || gesture.isEmpty() || gesture.equals(lastGesture)) return;
        lastGesture = gesture;
        String kind = gesture.substring(gesture.indexOf(':') + 1);
        String words = GESTURE_WORDS.get(kind);
        if (words != null) addEvent("the player " + words, "gesture");
    }

    static final Map<String, String> GESTURE_WORDS = Map.ofEntries(
        Map.entry("shout", "shouted \"Hey!\" to get your attention"), Map.entry("wavehi", "waved hello at you"),
        Map.entry("wavebye", "waved goodbye"), Map.entry("clap", "clapped"), Map.entry("thumbsup", "gave you a thumbs-up"),
        Map.entry("thankyou", "thanked you with a gesture"), Map.entry("insult", "made a rude, insulting gesture at you"),
        Map.entry("stop", "signalled you to stop"), Map.entry("surrender", "put his hands up"),
        Map.entry("thumbsdown", "gave you a thumbs-down"), Map.entry("followme", "signalled you to follow him"),
        Map.entry("comehere", "waved you over to him"), Map.entry("yes", "nodded yes"), Map.entry("no", "shook his head no"),
        Map.entry("shrug", "shrugged"), Map.entry("undecided", "made an unsure gesture"),
        Map.entry("ceasefire", "signalled to hold fire"), Map.entry("signalok", "signalled OK"),
        Map.entry("moveout", "signalled to move out"), Map.entry("freeze", "signalled you to freeze"),
        Map.entry("followbehind", "signalled you to follow behind him"), Map.entry("signalfire", "signalled to open fire"),
        Map.entry("comefront", "signalled you to come up front"), Map.entry("salute", "saluted you"));

    String lastPack = "";

    /** What she is doing now and next (Executor.nowLines), read by BrainLink.now() for his view of her schedule. */
    public static volatile String nowLines = "";

    boolean choresChecked = false;

    /** Loaded while she was at her chores at home: she still is (her plan is not kept with the save). Once a load. */
    void resumeChores(Snapshot s) {
        if (choresChecked) return;
        choresChecked = true;
        if (s.choresSaved == null || s.choresSaved.isEmpty()) return;
        String[] p = s.choresSaved.split("\\|", 2);
        String[] ta = (p.length > 1 ? p[1] : "all:").split(":", 2);
        Map<String, Object> params = new LinkedHashMap<>();
        params.put("job", p[0].isEmpty() ? "animals" : p[0]);
        params.put("task", ta[0].isEmpty() ? "all" : ta[0]);
        if (ta.length > 1 && !ta[1].isEmpty()) params.put("which", ta[1]);
        Contract.Plan plan = new Contract.Plan();
        plan.steps.add(new Contract.Step("chores", null, params, null));
        Log.info("brain", "loaded at her chores: " + s.choresSaved);
        report(executor.setPlan(plan, now()));
    }

    /** HOME as she knows it, for the body: chores start only at home (2026-12-10). */
    static volatile Anchors.Anchor home;

    /** Inside HOME, or this close to its middle (a pen or a coop beside the house). */
    static boolean atHome(double x, double y, double z) {
        Anchors.Anchor h = home;
        if (h == null) return false;
        double[] c = h.center();
        if (h.contains(x, y, z)) return true;
        // A home from before it had a yard: this near its middle (a pen or a coop beside the house).
        return h.parts.isEmpty() && Math.hypot(c[0] - x, c[1] - y) <= HOME_NEAR_TILES && Math.abs(h.z - z) < 1;
    }

    /** For her fetching (NpcJobs.searchSquares): HOME's outer box {x1, y1, x2, y2} while she is at home, else null. */
    public static double[] homeBox(double x, double y, double z) {
        Anchors.Anchor h = home;
        if (h == null || !atHome(x, y, z)) return null;
        double x1 = h.x1, y1 = h.y1, x2 = h.x2, y2 = h.y2;
        for (Anchors.Part p : h.parts) {
            x1 = Math.min(x1, p.x1);
            y1 = Math.min(y1, p.y1);
            x2 = Math.max(x2, p.x2);
            y2 = Math.max(y2, p.y2);
        }
        return new double[] {x1, y1, x2, y2};
    }

    /** That spot is part of HOME, on any floor. */
    public static boolean inHome(double x, double y) {
        Anchors.Anchor h = home;
        return h != null && h.contains(x, y, null);
    }

    private String lastHomeEdit = null, lastHomeZones = null;

    private static boolean sameParts(List<Anchors.Part> a, List<Anchors.Part> b) {
        if (a.size() != b.size()) return false;
        for (int i = 0; i < a.size(); i++) {
            Anchors.Part p = a.get(i), q = b.get(i);
            if (p.x1 != q.x1 || p.y1 != q.y1 || p.x2 != q.x2 || p.y2 != q.y2 || p.z != q.z) return false;
        }
        return true;
    }

    /** His home drawing tool and the animal zones he marked (LLMNPC_Home.lua): HOME grows or shrinks by them. */
    void hearHome(Body.Snapshot s) {
        Anchors.Store store = interp.anchors;
        if (lastHomeEdit == null) lastHomeEdit = s.homeEdit;          // what was there at load is done already
        if (!s.homeEdit.isEmpty() && !s.homeEdit.equals(lastHomeEdit)) {
            lastHomeEdit = s.homeEdit;
            String[] f = s.homeEdit.split("\\|");
            if (f.length >= 3 && f[1].equals("add")) {
                List<Anchors.Part> box = Anchors.parseParts(f[2], "drawn");
                if (!box.isEmpty()) {
                    Anchors.Part p = box.get(0);
                    Anchors.Anchor h = store.get("HOME");
                    if (h == null) {
                        h = new Anchors.Anchor("HOME", "home", "area", p.x1, p.y1, p.x2, p.y2, p.z, new ArrayList<>(List.of("our house")));
                        h.shape = "drawn";
                    } else {
                        h.parts.add(p);
                    }
                    store.put(h);           // quietly: she said "I thought this was home?" at each piece (2026-12-10)
                }
            } else if (f.length >= 3 && f[1].equals("remove")) {
                String[] n = f[2].split(":");
                Anchors.Anchor h = store.get("HOME");
                if (h != null && n.length >= 3) {
                    double x = Double.parseDouble(n[0]) + 0.5, y = Double.parseDouble(n[1]) + 0.5, z = Double.parseDouble(n[2]);
                    // A piece he drew there goes first; the yard under it stays (it follows the fences anyway).
                    boolean drawnHere = h.parts.stream().anyMatch(p -> p.contains(x, y, z) && p.from.equals("drawn"));
                    boolean gone = h.parts.removeIf(p -> p.contains(x, y, z) && (!drawnHere || p.from.equals("drawn")));
                    if (!gone && x >= h.x1 && x < h.x2 && y >= h.y1 && y < h.y2) {
                        if (h.parts.isEmpty()) {
                            store.forget("HOME");
                            return;
                        }
                        Anchors.Part first = h.parts.remove(0);       // the rest of it stays home
                        h.x1 = first.x1; h.y1 = first.y1; h.x2 = first.x2; h.y2 = first.y2; h.z = first.z;
                        h.shape = "drawn";
                        gone = true;
                    }
                    if (gone) {
                        store.put(h);
                    }
                }
            }
        }
        // He is in the house that is HOME: its yard as the fences now stand (a home from before yards, or a fence he
        // built or took down since).
        Anchors.Anchor house = store.get("HOME");
        double[] b = s.playerBuilding;
        if (house != null && house.shape.equals("building") && b != null && !s.playerYard.isEmpty()
                && b[0] == house.x1 && b[1] == house.y1 && b[2] == house.x2 && b[3] == house.y2) {
            List<Anchors.Part> yard = Anchors.parseParts(s.playerYard, "yard");
            List<Anchors.Part> had = new ArrayList<>();
            for (Anchors.Part p : house.parts) if (p.from.equals("yard")) had.add(p);
            if (!sameParts(had, yard)) {
                house.parts.removeIf(p -> p.from.equals("yard"));
                house.parts.addAll(yard);
                store.put(house);
                Log.info("brain", "HOME yard now " + yard.size() + " pieces");
            }
        }
        if (!s.homeZones.equals(lastHomeZones)) {
            lastHomeZones = s.homeZones;
            Anchors.Anchor h = store.get("HOME");
            if (h != null) {
                List<Anchors.Part> zones = Anchors.parseParts(s.homeZones, "zone");
                List<Anchors.Part> had = new ArrayList<>();
                for (Anchors.Part p : h.parts) if (p.from.equals("zone")) had.add(p);
                if (!sameParts(had, zones)) {
                    h.parts.removeIf(p -> p.from.equals("zone"));
                    h.parts.addAll(zones);
                    store.put(h);
                }
            }
        }
    }

    /** Her character pack's events (LLMNPC_Packs.tell): the text as the pack wrote it. "a": answered like his words
     *  (he just gave her something, she reacts now); "r": a remark, which waits its turn to speak. */
    void hearPack(String field) {
        if (field == null || field.isEmpty() || field.equals(lastPack)) return;
        lastPack = field;
        String[] p = field.split(":", 3);
        if (p.length < 3) return;
        String text = NativeBody.fromHex(p[2]);
        if (!text.isBlank()) addEvent(text, "a".equals(p[1]) ? "pack" : "pack_remark");
    }

    /** The game loop (LLMNPC_Story): her start (2026-11-28), or he came back after dying. */
    void hearStory(String story) {
        if (story == null || story.isEmpty() || story.equals(lastStory)) return;
        lastStory = story;
        String kind = story.substring(story.indexOf(':') + 1);
        storyKind = kind;
        String name = snap == null || snap.playerName.isEmpty() ? "" : snap.playerName;
        if (kind.equals("called")) {
            addEvent("you saw someone out there, a stranger, the first living person in a long time, and shouted to him for"
                + " help through the window: you are shut in this house with the dead all round it. You will not walk out"
                + " into that crowd alone, but once he starts cutting them down you will open the door and fight beside him", "story");
        } else if (kind.equals("out")) {
            addEvent("he is cutting down the dead round the house: you unlocked the door and came out to fight beside him", "story");
        } else if (kind.equals("safe")) {
            // Her own check (2026-11-30): none of the dead left round the house while he is near.
            addEvent("the dead round the house have thinned out and none are close any more, so you unlocked the door and"
                + " came out on your own. Someone is out there nearby, the first living person in a long time", "story");
        } else if (kind.equals("back_in")) {
            // He died at her house and came back (2026-11-30): the same person to her, however he looks now.
            addEvent("the stranger you called to for help went down out there among the dead, and you thought he was gone."
                + " Now he is back, alive, though he may look a bit different, and you just shouted to him: you are still"
                + " shut in with the dead round the house. He is the one who came for you", "story");
        } else if (kind.equals("back_seen")) {
            // Seen coming back while she still fights (2026-12-14): a word to him then, not only once it is quiet.
            addEvent("the stranger who came for you went down out there among the dead, and you thought he was gone. Now"
                + " he is back, alive, though he may look a bit different: you just saw him coming. You are still fighting."
                + " One short line to him, shouted over the fight, your way. He is the one who came for you", "story");
        } else if (kind.equals("back_out")) {
            addEvent("the stranger who came for you went down in the fight out there, and you thought he was gone; you kept"
                + " fighting. Now he is back, alive, though he may look a bit different, and the dead round the house are"
                + " gone. He is the one who came for you", "story");
        } else if (kind.equals("named")) {
            addEvent("it is quiet now. You asked his name, and he said to call him \"" + name + "\". Take it"
                + " and call him that from now on. Answer in one short line: if it is an odd thing to be called, react to it"
                + " your way; otherwise just take it. Ask him nothing yet: you are about to ask whether you can come along", "story");
        } else if (kind.startsWith("joined")) {
            // Her thanks and her gift (2026-12-16): what he did for her, told once, and the walkie-talkie she
            // hands him as she joins, so the feature is taught inside the story.
            String did = kind.contains("+died") ? "he went down among the dead out there for you and still came back"
                : kind.contains("+kills") ? "he cut down the dead round your house (" + kind.substring(kind.indexOf("+kills") + 6)
                    + " of them) when you were shut in with no way out"
                : "he stayed around while you were shut in, the first living person in a long time";
            String gift = kind.contains("+radio")
                ? " You found two walkie-talkies while you were shut in that house, and you have just handed him one of them,"
                    + " switched on and set to yours: tell him you found two and this one is his, and why (so the two of you"
                    + " can talk when you are apart; you keep the other)."
                : "";
            addEvent("you asked whether you could come along, and he said yes: you go with him from now on. He knows your name"
                + " already: don't say it again. Thank him properly, in your own words, for what he did: " + did + ". Mean it; no gushing." + gift
                + " Three short sentences at most", "story");
        } else if (kind.equals("declined")) {
            addEvent("you asked whether you could come along, and he said no. You stay around here on your own; he can still"
                + " ask you later. One short line, your way", "story");
        } else if (kind.equals("rescued")) {
            addEvent("the player has reached you inside the house where you were trapped: he answered your call for help and"
                + " came for you. You are safe now, and from now on you go with him. Thank him in your own way, tell him your"
                + " name and ask his. You don't know him yet: relief, not gushing", "story");
        } else if (kind.equals("left")) {
            addEvent("the stranger who came by while the dead had you shut in your house walked off and left you to it. Hours"
                + " later the herd was gone and you got yourself out; now he is back, and you just told him: \"" + "Oh, look who"
                + " it is. There was a whole crowd of them on my porch and you just... left. Cool. I handled it. Don't expect a"
                + " thank-you." + "\" Carry on from that, your way", "story");
        } else if (kind.equals("wants")) {
            String price = snap != null && snap.phase.startsWith("wants:") ? snap.phase.substring(6) : "what you asked for";
            addEvent("he asked you to come along with him. After he left you to the herd, not for free: you just told him"
                + " you'd come once he finds you " + price + ". One short line at most", "story");
        } else if (kind.equals("brought")) {
            addEvent("he actually found what you asked for and gave it to you. You are going with him now. You are"
                + " softening, a little; don't make a thing of it", "story");
        } else if (kind.equals("respawn")) {
            addEvent("the player is back. He died, and you waited; now he has come back as someone who looks different, and"
                + " you have just greeted him: \"" + "Oh, you came back! But... do you look a bit different?" + "\". Carry on"
                + " from that in your own way; you know him and remember everything you shared"
                + (memory.player.isEmpty() ? "" : ". He goes by " + Py.split(memory.player).get(0) + " now: call him that"), "story");
        }
    }

    /** After she was down (NpcDowned), the first time they meet again: the rescue, or being left. */
    /** A cook of hers stopped with food still on the heat (2026-12-14): told once, so she goes back for it. */
    void hearLeftCooking(String left) {
        if (left == null || left.isEmpty() || left.equals(lastLeftCooking)) return;
        boolean again = lastLeftCooking.startsWith(left.substring(0, left.indexOf(':') + 1));
        lastLeftCooking = left;
        if (again) return;      // the same stop, its stove switched or its food taken out in part
        String[] parts = left.substring(left.indexOf(':') + 1).split("\\|");
        if (parts.length > 3) return;      // left on purpose (cook with leave): the step's own result said so
        String what = parts[0].replace("/", ", "), heat = parts.length > 1 ? parts[1] : "stove";
        boolean on = parts.length < 3 || parts[2].equals("1");
        addEvent("you stopped cooking and left " + what + " on the " + heat + (on ? ", which is still on: it burns if"
            + " nobody takes it out. A cook step goes back to it (nothing else needed), waits until it is done, takes it"
            + " out and turns the heat off" : ""), "step_interrupted");
    }

    void hearCameTo(String cameTo) {
        if (cameTo == null || cameTo.isEmpty() || cameTo.equals(lastCameTo)) return;
        lastCameTo = cameTo;
        String kind = cameTo.substring(cameTo.indexOf(':') + 1);
        if (kind.equals("rescued")) {
            // Starving or parched (2026-11-16): that is why she fell, and it would take her down again.
            String want = level(snap == null ? "" : snap.needs, "hungry") >= 3 ? "something to eat"
                : level(snap == null ? "" : snap.needs, "thirst") >= 3 ? "something to drink" : null;
            addEvent("you came to on the ground. You had blacked out from your wounds, and the player bandaged you and"
                + " helped you to your feet: he saved your life. You are still weak and unsteady; you would like a rest in a bed"
                + " later, but you ask him first and do not go until he agrees."
                + (want != null ? " You are faint from hunger and thirst too: ask him for " + want + " first, before anything else." : "")
                + " Say what his help means to you, in your own way", "came_to");
        } else if (kind.equals("abandoned")) {
            addEvent("the player is with you again. The last time you saw him you had blacked out from your wounds,"
                + " and he left you lying there; you woke alone, hurt, and made it home by yourself. Tell him how that felt", "came_to");
        }
    }

    static int level(String needs, String name) {
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("\\b" + name + ":(\\d)").matcher(needs == null ? "" : needs);
        return m.find() ? Integer.parseInt(m.group(1)) : 0;
    }

    long buildSeen = -1;
    String lastBuildEvent = "";
    String buildFailKey = "";
    double buildFailAt = Double.NEGATIVE_INFINITY;
    static final double BUILD_FAIL_AGAIN_S = 120.0;

    /**
     * The things the player marks with his build cursor (LLMNPC_Build): she builds them without her brain; it
     * hears how it goes. A start and a stop are news; finishing his list or failing calls it, so she can say so.
     * While her own "build" step runs, its status says the same, so only the start of the list is told then.
     */
    void hearBuild(String build) {
        long seq = NativeBody.buildSeq(build);
        if (seq <= buildSeen) return;
        boolean first = buildSeen < 0;
        buildSeen = seq;
        if (first) return;   // already there when the brain started: old news
        String[] p = NativeBody.buildParts(build);
        String event = p[1], what = p[2], detail = p[3];
        int left = p[4].matches("[0-9]+") ? Integer.parseInt(p[4]) : 0;
        boolean held = p[5].equals("1");
        boolean ownStep = executor.current != null && "build".equals(executor.current.module);
        String previous = lastBuildEvent;
        lastBuildEvent = event;
        switch (event) {
            case "building" -> {
                if (!previous.equals("building") && !previous.equals("done") && !previous.equals("waiting")) {
                    addEvent("the player marked a spot with his build cursor for you to build a " + what + " there; you are"
                        + " building it now" + (left > 0 ? ", with " + left + " more he marked after it" : "")
                        + ". It is his order: keep at it unless he says otherwise", "told");
                }
            }
            case "done" -> {
                if (left == 0 && !ownStep) addEvent("you finished all the player marked for you (the " + what + " last): nothing is left, so no build step now; tell him, and carry on as before", "build");
            }
            case "failed" -> {
                if (ownStep) return;
                // The same failure again soon (he marked another spot and the stuck one was tried first): known.
                String key = what + "|" + detail;
                boolean again = key.equals(buildFailKey) && now() - buildFailAt < BUILD_FAIL_AGAIN_S;
                buildFailKey = key;
                buildFailAt = now();
                addEvent("you could not build the " + what + " the player marked: " + detail
                    + (held ? ". The rest of his list waits; once he gives you what you need or tells you to carry on, plan the build step"
                    : left > 0 ? ". You go on with the next thing he marked" : ""), again ? "told" : "build");
            }
            case "stopped" -> addEvent("you stopped building the " + what + " for another order; " + left
                + " thing" + (left != 1 ? "s" : "") + " he marked still to build: plan the build step to carry on when he wants", "told");
            case "cancelled" -> addEvent("the player called off the building", "told");
            default -> { }
        }
    }

    String lastRestAsk = "";

    /** Weak after being down, at home (or anywhere, with no home) and it is quiet: she asks to rest in a bed. */
    void hearRestAsk(String restAsk) {
        if (restAsk == null || restAsk.isEmpty() || restAsk.equals(lastRestAsk)) return;
        lastRestAsk = restAsk;
        addEvent("you are still weak from being knocked out, and it is quiet now. Tell the player, in your own words,"
            + " that you need a few hours in a bed to get your strength back, and wait for his word. Only if he agrees, plan the sleep step:"
            + " you will go to the nearest bed", "rest_ask");
    }

    /** Seated in his car, a walk to somewhere farther than this is one he drives them to (Brain.accept). */
    static final double DRIVEN_TILES = 50;

    static boolean heDrives(Snapshot s) {
        return Notice.levels(s.playerDrive).getOrDefault("driver", 0) == 1;
    }

    /** A move_to farther than DRIVEN_TILES from her, or a move_dir of more tiles than that. */
    boolean farOnFoot(Step step, Snapshot s) {
        if (step.module.equals("move_dir")) {
            Object tiles = step.params.get("tiles");
            return tiles instanceof Number n && n.doubleValue() > DRIVEN_TILES;
        }
        if (!step.module.equals("move_to") || step.target == null) return false;
        double[] at = null;
        Anchors.Anchor anchor = interp.anchors.get(step.target);
        if (anchor != null) at = anchor.center();
        Handles.Known known = interp.registry.known.get(step.target);
        if (at == null && known != null) at = new double[]{known.x, known.y};
        return at != null && Math.hypot(at[0] - s.x, at[1] - s.y) > DRIVEN_TILES;
    }

    /** Both of them this close to the middle of HOME: "very close to home", she goes to bed there by herself. */
    static final double HOME_NEAR_TILES = 30;
    static final int VERY_TIRED_LEVEL = 3;
    String tiredTold = "";   // "", "away" or "home": what she was told this tired spell

    /**
     * Very tired with him (2026-11-26): close to home she just goes to bed there and says so (he can call her
     * back); away from home she asks him first. Once per tired spell, again when they reach home after she asked.
     */
    void hearTired(Snapshot s) {
        int level = 0;
        for (String part : s.needs.split(",")) {
            String[] kv = part.split(":");
            if (kv.length == 2 && kv[0].trim().equals("tired")) {
                try {
                    level = Integer.parseInt(kv[1].trim());
                } catch (NumberFormatException ignored) { }
            }
        }
        if (level < VERY_TIRED_LEVEL) {
            tiredTold = "";
            return;
        }
        if (s.asleep || s.weak || s.fighting || !s.reflex.isEmpty() || tiredTold.equals("home")) return;
        if (executor.current != null && !Set.of("follow", "wait", "rest").contains(executor.current.module)) return;
        for (Body.Entity e : s.entities) {
            if ("Z".equals(e.kind) && Math.hypot(e.x - s.x, e.y - s.y) < 15) return;
        }
        Anchors.Anchor home = interp.anchors.get("HOME");
        boolean near = false;
        if (home != null) {
            double[] c = home.center();
            near = Math.hypot(c[0] - s.x, c[1] - s.y) <= HOME_NEAR_TILES
                && Math.hypot(c[0] - s.playerX, c[1] - s.playerY) <= HOME_NEAR_TILES;
        }
        String now = near ? "home" : "away";
        if (now.equals(tiredTold)) return;
        tiredTold = now;
        if (near) {
            addEvent("you are very tired, and the two of you are close to home: go to bed there now, by yourself. Tell"
                + " the player in a few words that you are off to bed (he can call you back any time), then plan move_to"
                + " HOME, then sleep. If he asks you to stay with him or come along, you do that instead", "tired");
        } else {
            addEvent("you are very tired, and you are away from home. Tell the player so in your own words and ask"
                + " whether you may sleep now, or once you are home. Plan the sleep step only if he agrees; until then"
                + " you keep going with him", "tired");
        }
    }

    String lastJournal = "";

    /** Her journal (2026-11-25): a quiet evening to write today's entry, or a moment to ask him for a journal. */
    void hearJournal(String journal) {
        if (journal == null || journal.isEmpty() || journal.equals(lastJournal)) return;
        lastJournal = journal;
        String[] p = journal.split(":", 3);
        if (p[0].equals("write") && p.length == 3) {
            addEvent("it is a quiet evening (" + p[2] + "), and you carry a journal and a pen: a good moment for today's"
                + " entry. Plan the journal step now, unless something more pressing is going on. Write it as yourself, a"
                + " few sentences: what you and the player went through today (the \"Today so far\" list: only what is there"
                + " happened), things you saw and what you make of them,"
                + " how you feel. Your own thoughts, not a report", "journal_due");
        } else if (p[0].equals("ask") && p.length == 3) {
            String what = p[2].equals("pen") ? "a pen or pencil" : p[2].equals("journal") ? "a notebook or journal" : "a notebook and a pen";
            addEvent("you would like to keep a journal, but you have no " + what + ". If it feels right, ask the player in"
                + " your own words, briefly, whether he could find you " + (p[2].equals("both") ? "them" : "one")
                + (p[1].equals("1") ? "" : " (you asked once before: say so lightly)") + ". Do not ask again unless he brings it up",
                "journal_ask");
        }
    }

    void stopDeciding() {
        executor.clear();
        events.clear();
        pendingTrigger = null;
        heardAt = null;
        retry = null;
        generation++;
    }

    void addEvent(String text, String trigger) {
        Log.info("brain", "event " + trigger + ": " + text);
        events.add(text);
        if (library != null) library.note(text, now());
        memory.addShortTerm(text, now());
        if (Contract.WAKES.contains(trigger) && pendingTrigger == null) {
            pendingTrigger = trigger;
            pendingSince = now();
        }
    }

    /** A step done on the spot by the brain (Executor.act): a place she knows marked on his map. */
    String[] act(Step step) {
        if (!step.module.equals("mark_map")) return new String[]{"failed", "nothing does that"};
        Places places = Places.active;
        Places.Place p = places == null || snap == null ? null : places.toMark((String) step.params.get("place"), snap.x, snap.y);
        if (p == null) return new String[]{"failed", "you do not know where one is: nothing was marked; tell him so"};
        body.markMap(p.x(), p.y(), p.label());
        return new String[]{"succeeded", "you marked the " + p.label() + " on his map"};
    }

    static final double REJOIN_TILES = 4.0;    // he caught up with her
    static final double REJOIN_AWAY_TILES = 6.0;   // or walked this much further off than when she got there

    /** Sent ahead while following, the walk done: following again once he catches up or walks on (Executor.ahead). */
    void rejoin(Snapshot s, double now) {
        if (!executor.ahead || executor.current != null || !s.alive || s.playerHealth <= 0) return;
        double gap = Math.hypot(s.x - s.playerX, s.y - s.playerY);
        boolean level = Math.floor(s.z) == Math.floor(s.playerZ);
        if (executor.aheadGap < 0) executor.aheadGap = gap;
        if (level && gap <= REJOIN_TILES) executor.rejoin(now, "he caught up");
        else if (gap >= executor.aheadGap + REJOIN_AWAY_TILES) executor.rejoin(now, "he walked on");
        else executor.aheadGap = Math.min(executor.aheadGap, gap);
    }

    void report(List<ModuleResult> list) {
        for (ModuleResult result : list) {
            log.write("step", "**", result.toJson());
            String name = result.module + "(" + (result.target != null ? result.target : "") + ")";
            String back = executor.wentBack != null && executor.current != null && executor.current.back
                ? "; " + executor.wentBack : "";
            if (result.status.equals("failed")) {
                noteFailure(name);
                addEvent(name + " failed: " + result.reason + back, "step_failed");
            } else if (result.status.equals("short")) {
                shortLeft = result.left;
                addEvent(named(result.target, name) + " came up short: " + result.reason + back, "step_short");
            } else if (result.status.equals("interrupted")) {
                addEvent(name + " " + result.reason, "step_interrupted");
            } else if (executor.current == null || !back.isEmpty() || result.module.equals("loot_container")
                    || result.module.equals("pick_up") || JOB_STEPS.contains(result.module)) {
                Step after = executor.current;
                boolean waiting = (result.module.equals("loot_container") || result.module.equals("pick_up")) && lastHeardAt != null
                    && now() - lastHeardAt <= SEARCH_REPORT_S && (after == null || !WORK_STEPS.contains(after.module));
                // Her own work came out poorly (NativeBody.madeQuality, burnt food): she hears it at once and has her
                // say (2026-12-13), not only at the next quiet check-in, which may tell her to keep quiet.
                // A job he asked for that ends is told to her at once, like a search (2026-12-28: she put the nails in
                // the trunk and never said so). Not between two jobs of the same order.
                if (result.asked && JOB_STEPS.contains(result.module) && !result.module.equals("drop")
                        && (after == null || !(after.asked && JOB_STEPS.contains(after.module)))) waiting = true;
                boolean poor = POOR_WORK.matcher(result.reason).find();
                java.util.regex.Matcher took = TOOK.matcher(result.reason);
                while (took.find()) {
                    tookHandle = result.target == null ? "" : result.target;
                    tookName = took.group(1).trim().toLowerCase();
                    tookAt = now();
                }
                addEvent(named(result.target, name) + " done: " + result.reason + back,
                    waiting ? "search_done" : poor ? "own_work" : "step_done");
            }
            if ((result.module.equals("loot_container") || result.module.equals("pick_up")) && result.target != null
                    && interp.registry.known.containsKey(result.target)) {
                interp.registry.known.get(result.target).notes.put("searched", now());
            }
            if (result.status.equals("succeeded") && result.module.equals("heal")) episodes.healDone("P1".equals(result.target));
            if (JOB_STEPS.contains(result.module) && !result.status.equals("interrupted")) {
                lastJobEnded = result.module;
                lastJobEndedAt = now();
            }
            if ((result.status.equals("succeeded") || result.status.equals("short")) && !DAY_SKIPS.contains(result.module) && result.reason != null
                    && !result.reason.equals("arrived") && !result.reason.startsWith("already")) {
                memory.didToday(result.module.equals("fight") ? "fought off the zombies (" + result.reason + ")" : result.reason);
            }
        }
    }

    /** His line names an amount: a number, or a word for all, both, half, a few. */
    static final Pattern AMOUNT_SAID = Pattern.compile("\\b(\\d+|one|two|three|four|five|six|seven|eight|nine|ten|eleven|twelve|dozen|couple|pair|few"
        + "|both|half|all|every|everything|each|whole|lot|rest|many|much)\\b", Pattern.CASE_INSENSITIVE);

    /**
     * A craft step for more than one, on a line of his that names no amount, when he is not answering a question of
     * hers: she picked the number herself.
     */
    private boolean guessesAmount(Plan plan) {
        boolean more = false;
        for (Step s : plan.steps) {
            Object n = s.params.get("count");
            if (s.module.equals("craft") && ("all".equals(n) || (n instanceof Number c && c.intValue() > 1))) more = true;
        }
        if (!more || AMOUNT_SAID.matcher(lastHeardText).find()) return false;
        String hers = "";
        for (String line : conversation) if (line.startsWith("You: ")) hers = line;     // her last line before his
        return !hers.contains("?");
    }


    private boolean dropsAll(Plan plan, double now) {
        if (plan.steps.isEmpty()) return false;
        brakeRepeats(plan, now);
        return plan.steps.isEmpty();
    }

    /** A reply written before its step failed asks for that step again (2026-12-28: pick_up failed, and 3 s later the
     *  reply that was already on its way had her try the same pick_up): those steps are left out, without a word,
     *  since the turn the failure itself starts answers it. */
    private boolean dropsLate(Plan plan, Decision d, double now) {
        if (plan.steps.isEmpty()) return false;
        double asked = now - d.latencyS;
        plan.steps.removeIf(s -> {
            double[] f = failedSteps.get(s.module + "(" + (s.target != null ? s.target : "") + ")");
            boolean late = f != null && f[1] > asked && f[1] <= now;
            if (late) Log.info("brain", "dropped " + s.describe() + ": it failed while this reply was on its way");
            return late;
        });
        return plan.steps.isEmpty();
    }

    private void noteFailure(String key) {
        double x = snap != null ? snap.x : 0, y = snap != null ? snap.y : 0, t = now();
        double[] f = failedSteps.get(key);
        String place = snap != null && snap.place != null ? snap.place : "";
        if (f == null || t - f[1] > FAILED_AGAIN_S || Math.hypot(x - f[2], y - f[3]) > FAILED_MOVED_TILES
                || !place.equals(failedPlace.getOrDefault(key, place))) {
            f = new double[]{0, 0, x, y};
        }
        failedPlace.put(key, place);
        f[0]++;
        f[1] = t;
        failedSteps.put(key, f);
        lastFailCount = (int) f[0];
    }

    /** Drops steps that already failed twice the same way with nothing changed (see FAILED_AGAIN_S). */
    private void brakeRepeats(Plan plan, double now) {
        List<Step> kept = new ArrayList<>();
        for (Step s : plan.steps) {
            String key = s.module + "(" + (s.target != null ? s.target : "") + ")";
            double[] f = failedSteps.get(key);
            // Somewhere else is a change too, however near (2026-12-08: in through the garage window, a step from
            // where searching it had failed twice outside, she was told nothing had changed and did not search it).
            boolean same = f != null && f[0] >= 2 && now - f[1] <= FAILED_AGAIN_S && snap != null
                && Math.hypot(snap.x - f[2], snap.y - f[3]) <= FAILED_MOVED_TILES
                && java.util.Objects.equals(snap.place, failedPlace.getOrDefault(key, snap.place));
            if (same) {
                Log.info("brain", "repeat brake: dropped " + key + " (failed " + (int) f[0] + " times)");
                addEvent(key + " already failed " + (int) f[0] + " times in the last minute and nothing has changed, so you"
                    + " did not try it again. Do something else; tell the player once if he should know.", "repeat_blocked");
                continue;
            }
            kept.add(s);
        }
        plan.steps = kept;
    }

    // What she picked up last, for a while: asked for a second one like it seconds later, she said "Already got it."
    // with that second one beside her in the list (in game, 2026-12-22; wording alone did not stop it, twice).
    // The second one's line now says it is another one.
    private static final java.util.regex.Pattern TOOK = java.util.regex.Pattern.compile("picked up (?:the |an? )([^()\\d,;][^(),;]*)");
    private static final double TOOK_REMEMBERED_S = 180;
    private String tookHandle = "", tookName = "";
    private double tookAt = -1e9;

    private void noteSecondOne() {
        if (tookName.isEmpty() || now() - tookAt > TOOK_REMEMBERED_S) return;
        for (int i = 0; i < interp.reference.size(); i++) {
            String line = interp.reference.get(i);
            String[] parts = line.trim().split(" ", 2);
            if (!line.startsWith("  ") || parts.length < 2 || !parts[0].matches("[OI]\\d+") || parts[0].equals(tookHandle)) continue;
            String label = parts[1].split(":", 2)[0].trim().toLowerCase();
            if (label.contains(tookName) || tookName.contains(label)) {
                interp.reference.set(i, line + ", another one: not the " + (tookHandle.isEmpty() ? "one" : tookHandle) + " you picked up before");
            }
        }
    }

    String named(String handle, String name) {
        Handles.Known item = handle != null && !handle.isEmpty() ? interp.registry.known.get(handle) : null;
        return item != null ? name.replace("(" + handle + ")", "(" + handle + " " + item.label + ")") : name;
    }

    void maybeAskEarly() {
        Step current = executor.current;
        Double progress = executor.progress();
        if (progress == null || progress < EARLY_REQUEST_AT || askedEarlyFor == current) return;
        askedEarlyFor = current;
        addEvent("your current step is nearly done; plan what comes after it", "step_nearly_done");
        if ("step_nearly_done".equals(pendingTrigger)) pendingSince -= EVENT_DEBOUNCE_S;
    }

    // Memory kept with the world (2026-11-13): the game's save folder holds a copy of her memory and
    // anchors, written each time the game saves. Loading a save brings that copy back, so she remembers
    // what the world remembers (a reload of an older save forgets what came after it). The live files
    // stay in Lua/llmnpc as before; replays, with no world, are unchanged.
    /** The current save's folder for her copy (set by the game link); null outside the game. */
    public volatile java.util.function.Supplier<File> worldDir = null;
    String adoptedFor = null;

    /** In the game: her memory is kept with the save in this folder and stamped in in-game hours. */
    public void useWorld(java.util.function.Supplier<File> dir) {
        memory.stampClock = () -> snap != null && snap.worldHours >= 0 ? snap.worldHours : 0;
        memory.worldStamps = true;
        worldDir = dir;
    }

    /** This world's id, kept in its save folder (llmnpc/world.txt); "" outside the game. */
    String worldId = "";

    /**
     * Her working copy (Lua/llmnpc/memory/<save name>.json) is the save's own when the save has one. When it has
     * none, a working copy left by another world of the same name is set aside, never used: what she remembers
     * belongs to one world (2026-11-28). The copy of this same world that the game closed on before it
     * saved (it carries this world's id) is kept.
     */
    void adoptWorldCopy(File memoryFile, File anchorsFile) {
        if (worldDir == null) return;
        try {
            File dir = worldDir.get();
            dir.mkdirs();
            File idFile = new File(dir, "world.txt");
            // What she has said about her life is this world's own too (Life.useWorld).
            if (life != null) life.useWorld(dir, idFile.exists());
            if (idFile.exists()) worldId = Py.strip(java.nio.file.Files.readString(idFile.toPath(), java.nio.charset.StandardCharsets.UTF_8));
            if (worldId.isEmpty()) {
                worldId = java.util.UUID.randomUUID().toString();
                java.nio.file.Files.writeString(idFile.toPath(), worldId, java.nio.charset.StandardCharsets.UTF_8);
            }
            File mem = new File(dir, "memory.json"), anc = new File(dir, "anchors.json");
            // The working copies are this world's own only when they carry its id. (They counted as ours whenever
            // the save had a memory file: a save with memory and no places then took another world's HOME.)
            boolean ours = worldId.equals(worldOf(memoryFile));
            if (mem.exists()) {
                memoryFile.getParentFile().mkdirs();
                java.nio.file.Files.copy(mem.toPath(), memoryFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else if (!ours) {
                setAside(memoryFile);
            }
            if (anc.exists()) {
                anchorsFile.getParentFile().mkdirs();
                java.nio.file.Files.copy(anc.toPath(), anchorsFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            } else if (!ours) {
                setAside(anchorsFile);
            }
            Log.info("memory", (mem.exists() ? "memory taken from the save: " : "no memory in the save yet: ") + dir);
        } catch (Exception exc) {
            Log.warn("memory", "could not read the save's memory: " + exc);
        }
    }

    /**
     * The working files' name for a save. Names with other characters than these (Chinese save names...) all
     * became the same row of underscores: such a name now carries a mark of its own.
     */
    static String workingName(String save) {
        String name = save.replaceAll("[^A-Za-z0-9_.-]", "_");
        return name.equals(save) ? name : name + "-" + Integer.toHexString(save.hashCode());
    }

    static String worldOf(File memoryFile) {
        try {
            Object data = Py.loads(java.nio.file.Files.readString(memoryFile.toPath(), java.nio.charset.StandardCharsets.UTF_8));
            return data instanceof Map<?, ?> m && m.get("world") instanceof String w ? w : "";
        } catch (Exception exc) {
            return "";
        }
    }

    /** Another world's working copy: renamed (".other-<time>.json"), not deleted. */
    static void setAside(File file) throws java.io.IOException {
        if (!file.exists()) return;
        File aside = new File(file.getParentFile(), file.getName().replaceAll("\\.json$", "") + ".other-" + System.currentTimeMillis() + ".json");
        java.nio.file.Files.move(file.toPath(), aside.toPath());
        Log.info("memory", "another world's copy set aside, not used: " + aside.getName());
    }

    /** The game saved: her memory and anchors go into the save folder too. Called on the game thread. */
    public void saveWithWorld() {
        if (worldDir == null || memory.path == null) return;
        try {
            File dir = worldDir.get();
            dir.mkdirs();
            memory.save();
            java.nio.file.Files.copy(memory.path.toPath(), new File(dir, "memory.json").toPath(),
                java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            File anc = interp.anchors.path;
            if (anc != null && anc.exists()) {
                java.nio.file.Files.copy(anc.toPath(), new File(dir, "anchors.json").toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }
            Log.info("memory", "saved with the world: " + dir);
        } catch (Exception exc) {
            Log.warn("memory", "could not save memory with the world: " + exc);
        }
    }

    // The last talk, described once it has gone quiet (in the game only), so a later session can recall
    // it without quoting it back.
    static final double DESCRIBE_AFTER_S = 30.0;
    long conversationVersion = 0, describedVersion = 0;
    double lastConverseAt = 0;
    volatile boolean describing = false;
    int heardThisSession = 0;

    void maybeDescribeTalk(double now) {
        if (worldDir == null || describing || conversationVersion == describedVersion || conversation.isEmpty()
                || now - lastConverseAt < DESCRIBE_AFTER_S) {
            return;
        }
        describing = true;
        long version = conversationVersion;
        String lines = String.join("\n", conversation);
        double at = memory.stamp();
        dispatch.accept(() -> {
            try {
                String text = llm.complete(Pronouns.of(TxtWords.LAST_TALK_SYSTEM, playerFemale, null), Pronouns.of(lines, playerFemale, playerName), null, true, null).text();
                if (text != null && !Py.strip(text).isEmpty()) {
                    memory.setLastTalk(Py.strip(text), at);
                    log.write("last_talk", "text", memory.lastTalk);
                    Log.info("memory", "last talk: " + memory.lastTalk);
                }
                describedVersion = version;
            } catch (Exception exc) {
                Log.warn("memory", "could not describe the last talk: " + exc);
                describedVersion = version;
            } finally {
                describing = false;
            }
        });
    }

    long lastExchange = 0;
    long lastSeen = 0;
    double lastNotice = Double.NEGATIVE_INFINITY;
    // A word about what he is doing (2026-12-11: "occasionally... don't make it too frequent and empty"): at most
    // one this often by her talk setting (quiet: never), and only when it is calm.
    static final Map<String, Double> NOTICE_GAPS = Map.of("normal", 360.0, "chatty", 180.0);
    String talkSetting = "normal";

    /** What she saw him do (LLMNPC_Watch): each into her day; now and then one worth a word, when it is calm. */
    String[] pendingNotice;          // kind, text: worth a word, waiting for a calm moment
    double pendingNoticeAt;
    static final double NOTICE_WAIT_S = 180.0, NOTICE_ZOMBIE_TILES = 12.0;

    void hearSeen(String field, double now) {
        if (pendingNotice != null && now - pendingNoticeAt > NOTICE_WAIT_S) pendingNotice = null;
        if (pendingNotice != null && noticeAllowed(now)) {
            String kind = pendingNotice[0], text = pendingNotice[1];
            pendingNotice = null;
            lastNotice = now;
            String ask = kind.equals("h")
                ? "(you have noticed a habit of his: " + text + ". If it strikes you right now, say one short line about"
                    + " it, the way a friend teases or wonders out loud; a new remark of yours, not an answer to the talk"
                    + " above. Or leave say empty. Start no new job.)"
                : "(you just saw him: " + text + ". If it means something to you, say one short line about it that names"
                    + " the thing; no empty praise. It is a new remark of yours, not an answer to the talk above. Or leave"
                    + " say empty. Start no new job.)";
            events.add(ask);
            if (pendingTrigger == null) {
                pendingTrigger = "pack_remark";
                pendingSince = now();
            }
        }
        if (field == null || field.isEmpty()) return;
        long newest = 0;
        List<String[]> fresh = new ArrayList<>();
        for (String part : Py.split(field, ";")) {
            String[] p = part.split(":", 3);
            if (p.length < 3) continue;
            try {
                long n = Long.parseLong(p[0].trim());
                newest = Math.max(newest, n);
                if (n > lastSeen) fresh.add(new String[] {p[1], NativeBody.fromHex(p[2].trim())});
            } catch (RuntimeException e) {
                // a damaged note is skipped
            }
        }
        if (newest < lastSeen) {   // the game was restarted: its count began again
            lastSeen = newest;
            return;
        }
        lastSeen = newest;
        for (String[] f : fresh) {
            String kind = f[0], text = f[1];
            if (text.isBlank()) continue;
            Log.info("brain", "seen " + kind + ": " + text);
            if (kind.equals("f") || kind.equals("r")) {
                memory.heDidToday(text);
                memory.addShortTerm("you saw the player: " + text, now);
            }
            if ((kind.equals("r") || kind.equals("h")) && NOTICE_GAPS.get(talkSetting) != null
                    && now - lastNotice >= NOTICE_GAPS.get(talkSetting)) {
                pendingNotice = new String[] {kind, text};   // the newest wins; said at the next calm moment
                pendingNoticeAt = now;
            }
        }
    }

    // Noticing how he is (Notice; 2026-12-16: he drove on dead tired and she said nothing). One thing at a time,
    // each topic once and then not for a good while, by her talk setting (quiet: never). Told with this one prompt
    // only: nothing of it is kept, so it cannot turn into a habit of hers.
    final Map<String, Double> caredAt = new HashMap<>();
    double lastCare = Double.NEGATIVE_INFINITY;
    static final Map<String, Double> CARE_GAPS = Map.of("normal", 150.0, "chatty", 75.0);
    static final double CARE_AGAIN_S = 900.0, CARE_AFTER_TALK_S = 20.0, CARE_ZOMBIE_TILES = 10.0;

    void hearHim(Snapshot s, double now) {
        Double gap = CARE_GAPS.get(talkSetting);
        if (gap == null || now - lastCare < gap || now - lastSaid < CARE_AFTER_TALK_S || !remarkAllowed(now)) return;
        if (lastHeardAt != null && now - lastHeardAt < CARE_AFTER_TALK_S) return;
        if (pendingTrigger != null || inFlight != 0) return;
        if (!s.recruited || !s.phase.isEmpty() || s.asleep || !"up".equals(s.down) || !s.playerInSight) return;
        if (s.fighting || s.defending || !s.reflex.isEmpty()) return;
        boolean inCar = s.riding.equals("seated");
        for (Body.Entity e : s.entities) {
            if (!inCar && "Z".equals(e.kind) && Math.hypot(e.x - s.x, e.y - s.y) < CARE_ZOMBIE_TILES) return;
        }
        String[] seen = Notice.pick(s, caredAt, now, CARE_AGAIN_S);
        if (seen == null) return;
        caredAt.put(seen[0], now);
        if (seen[0].startsWith("drive_")) {
            // Said at the wheel, it is said: not again on foot a few minutes later.
            caredAt.put(seen[0].substring(6), now);
            if (seen[0].equals("drive_tired")) {
                caredAt.put("drive_panic", now);
                caredAt.put("panic", now);
            }
        }
        lastCare = now;
        Log.info("brain", "notice " + seen[0] + ": " + seen[1]);
        events.add("(you notice: " + seen[1] + ". You care about him: say one short line about it, your own way: a worry, a"
            + " nudge, an offer to help, or a dry joke with warmth under it. Name what you see. It is a new remark of"
            + " yours, not an answer to the talk above. Start no new job.)");
        pendingTrigger = "pack_remark";
        pendingSince = now;
    }

    boolean noticeAllowed(double now) {
        Double gap = NOTICE_GAPS.get(talkSetting);
        if (gap == null || snap == null || now - lastNotice < gap || now - lastSaid < 20.0) return false;
        if (lastHeardAt != null && now - lastHeardAt < QUIET_AFTER_PLAYER_S) return false;
        if (!snap.recruited || !snap.phase.isEmpty() || snap.asleep || !"up".equals(snap.down)) return false;
        if (snap.fighting || snap.defending || !snap.reflex.isEmpty() || snap.bleeding) return false;
        for (Body.Entity e : snap.entities) {
            if ("Z".equals(e.kind) && Math.hypot(e.x - snap.x, e.y - snap.y) < NOTICE_ZOMBIE_TILES) return false;
        }
        return true;
    }

    /**
     * Items passed between the player and her (2026-11-13): each note goes into the conversation and her
     * short-term memory once, as context for what comes next; nothing here asks for a reply.
     */
    void hearExchanges(String field, double now) {
        if (field == null || field.isEmpty()) return;
        long newest = 0;
        List<long[]> numbers = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        for (String part : Py.split(field, ";")) {
            String[] p = Py.partition(part, ":");
            if (p[1].isEmpty()) continue;
            try {
                long n = Long.parseLong(Py.strip(p[0]));
                numbers.add(new long[] {n});
                texts.add(NativeBody.fromHex(Py.strip(p[2])));
                newest = Math.max(newest, n);
            } catch (RuntimeException e) {
                // a damaged note is skipped
            }
        }
        if (newest < lastExchange) lastExchange = 0;   // the game was restarted: its count began again
        for (int i = 0; i < numbers.size(); i++) {
            long n = numbers.get(i)[0];
            if (n <= lastExchange) continue;
            String text = texts.get(i);
            converse("(" + text + ")", now);
            memory.addShortTerm(text, now);
            log.write("exchange", "text", text);
            Log.info("brain", "exchange: " + text);
        }
        lastExchange = Math.max(lastExchange, newest);
    }

    public void hear(String speaker, String text, Map<String, Object> pointing) {
        onPlayerSpoke(speaker, text, now(), pointing);
    }

    void missionLine(String line) {
        double now = now();
        line = interp.spoken(line, false);
        speak(line, now);
        remember(recentLines, line, 6);
        converse("You: " + line, now);
    }

    static void remember(Deque<String> deque, String line, int max) {
        deque.addLast(line);
        while (deque.size() > max) deque.removeFirst();
    }

    // Notes the game adds to a line ("(over the radio)"): not the player's words, so a mission waiting for
    // "radio" must not hear them (2026-11-12: "amy, do you copy?" ended a wait until player_says(radio)).
    static final java.util.regex.Pattern GAME_NOTE = java.util.regex.Pattern.compile(
        "\\s*\\((?:over the radio|said into the walkie-talkie[^)]*)\\)\\s*$");

    void onPlayerSpoke(String speaker, String text, double now, Map<String, Object> pointing) {
        // The game sends every line as "Player"; once she knows his name she hears it from him by name
        // (2026-12-11: her answers to him read "P1 Player" while every other turn said his name).
        if ("Player".equals(speaker) && snap != null && !snap.playerName.isEmpty()) speaker = snap.playerName;
        playerName = speaker;
        interp.playerName = speaker;
        String heardLine = GAME_NOTE.matcher(text).replaceAll("");
        String trigger = executor.hear(heardLine, now, Conditions.wordsOf(npcName));
        // The word her mission waits for, inside a longer line: hers to judge (Executor.hear).
        String mention = trigger == null ? executor.mentioned(heardLine) : null;
        if (trigger != null) {
            converse(speaker + ": " + text, now);
            events.add("player said: " + text + " (your mission was waiting for '" + trigger + "')");
            log.write("heard", "speaker", speaker, "text", text, "trigger", trigger);
            Log.info("brain", "heard " + speaker + ": " + text + " (mission trigger " + trigger + ")");
            return;
        }
        interp.hear(text);
        noteSecondOne();
        if (library != null) {
            List<String> found = library.lookup(text, snap, now, "");
            if (found.isEmpty() && FOLLOW_UP.matcher(text).find() && !lastTopic.isEmpty()) {
                found = library.lookup(lastTopic + " " + text, snap, now, "");
            } else if (!found.isEmpty()) {
                lastTopic = text;
            }
            interp.reference.addAll(found);
            heardReference = new ArrayList<>(interp.reference);
            lookupsLeft = 1;
        }
        String said = text;
        // The mouse only hints at "this"/"that": a line without such a word carries no cursor cue ("wait
        // right where you are" sent her to the rug under the mouse, 2026-11-14). A right-click always counts.
        if (pointing != null && Boolean.TRUE.equals(pointing.get("cursor")) && !POINTING_WORDS.matcher(text).find()) {
            pointing = null;
        }
        if (pointing != null && snap != null) {
            String[] pointed = interp.pointed(pointing);
            String line = pointed[0], label = pointed[1];
            interp.reference.add(0, line);
            if (library != null && !Boolean.TRUE.equals(pointing.get("cursor"))) {
                String words = label.length() >= 2 && Character.isUpperCase(label.charAt(0)) && Character.isDigit(label.charAt(1))
                    ? Py.split(label, " ", 1).get(Py.split(label, " ", 1).size() - 1) : label;
                int added = 0;
                for (String f : library.lookup(words, snap, now, "")) {
                    if (added >= 3) break;
                    if (!interp.reference.contains(f)) {
                        interp.reference.add(f);
                        added++;
                    }
                }
            }
            heardReference = new ArrayList<>(interp.reference);
            said = text + (Boolean.TRUE.equals(pointing.get("cursor")) ? " [mouse over " : " [pointing at ") + label + "]";
            log.write("pointed", "spot", pointing, "line", line);
        }
        converse(speaker + ": " + said, now);
        if (++heardThisSession >= 3) memory.carried = false;   // the talk has moved on from last time
        // Only her name or "you there?" (2026-12-12): she answers with a word, and calls again and again show.
        String calls = "";
        if (Voice.isCallOnly(text, npcName)) {
            callsAt.addLast(now);
            while (!callsAt.isEmpty() && now - callsAt.peekFirst() > CALLS_WINDOW_S) callsAt.removeFirst();
            answeringCall = true;
            calls = callsAt.size() >= 2
                ? " (he has called you " + callsAt.size() + " times in the last minute or so: a word or two back, not where you are)"
                : " (a call: a word or two back, not where you are)";
        } else {
            answeringCall = false;
            callsAt.clear();
        }
        // Where a place he asks about is, for sure (Places): told with his line, so her answer is the map's.
        Places places = Places.active;
        String where = places != null && snap != null ? places.asked(text, snap.x, snap.y) : "";
        if (!where.isEmpty()) calls += " (" + where + ")";
        if (mention != null) {
            calls += " (your mission waits for him to say '" + mention + "'. This line has the word in it but is more than"
                + " the word: if he is giving you that signal in his own words, reply {\"v\": 1, \"say\": \"<short>\","
                + " \"keep_mission\": true, \"cue\": \"" + mention + "\"}; if he is not (not yet, a question, something else),"
                + " it goes on waiting)";
        }
        events.add("player said: " + said + calls);
        for (String line : recentLines) {
            if (Voice.saysStill(line)) {
                events.add("you said lately that you are here or still at something (\"" + line
                    + "\"): he knows, so not again; other words, or just answer");
                break;
            }
        }
        pendingTrigger = "player_spoke";
        pendingSince = now - EVENT_DEBOUNCE_S;
        heardAt = now;
        lastHeardAt = now;
        noticeInsisting(text, now);
        lastHeardText = text;
        quickLineDue = snap != null && !snap.reflex.isEmpty() ? now + QUICK_LINE_AFTER_S : now + THINKING_AFTER_S;
        retry = null;
        generation++;
        log.write("heard", "speaker", speaker, "text", text);
        Log.info("brain", "heard " + speaker + ": " + text);
    }

    /**
     * His words and the fight (2026-12-14): told to stop fighting or come while the dead are about, she holds
     * back (only what is right on her) until he asks her to fight or it is quiet; her own fight steps are dropped
     * meanwhile. Asked to fight, she stops holding back. True when his line just started holding back.
     */
    boolean holdBackFor(Plan plan, Decision d) {
        if (snap == null || !(body instanceof NativeBody nb)) return false;
        boolean spoke = d.trigger.equals("player_spoke");
        String line = spoke ? lastHeardText : "";
        boolean noFight = NO_FIGHT.matcher(line).find();
        // A zombie he marked and a fight she planned for his line: he asked, whatever his words ("go get taht one",
        // 2026-12-22: the word list missed it, and she said "I'll take care of her" and did nothing).
        Step marked = spoke && !noFight ? plan.steps.stream().filter(s -> s.module.equals("fight")).findFirst().orElse(null) : null;
        String at = marked != null ? interp.markedZombieAt() : "";
        if (!at.isEmpty()) marked.params.put("at", at);
        boolean fightAsked = !noFight && (FIGHT_ASKED.matcher(line).find() || !at.isEmpty());
        boolean holding = snap.holdBack;
        boolean started = false;
        if (fightAsked) {
            if (holding) nb.holdBack(false);
            holding = false;
        } else if (spoke && (noFight || (COME_AWAY.matcher(line).find() && !plan.steps.isEmpty()
                && AWAY_STEPS.contains(plan.steps.get(0).module) && deadAbout()))) {
            if (!holding) {
                nb.holdBack(true);
                started = true;
                Log.info("brain", "holding back: he said \"" + line + "\"");
            }
            holding = true;
        }
        if (holding && plan.steps.removeIf(s -> s.module.equals("fight"))) {
            Log.info("brain", "dropped fight: holding back until he asks her to fight");
            if (plan.steps.isEmpty() && executor.current != null && executor.current.module.equals("fight")) {
                plan.steps.add(new Step("follow", "P1", new LinkedHashMap<>(), null));
            }
        }
        return started;
    }

    /** A zombie she knows of within 12 tiles, or a fight or reflex going on. */
    boolean deadAbout() {
        if (!snap.reflex.isEmpty() || snap.fighting) return true;
        for (Body.Entity e : snap.entities) {
            if ("Z".equals(e.kind) && Math.hypot(e.x - snap.x, e.y - snap.y) <= 12) return true;
        }
        return false;
    }

    // Her own last lines, for the note on her own talk (Voice.habitNote). In memory only: nothing of it is saved.
    final Deque<String> ownLines = new ArrayDeque<>();
    public String story = "";   // her card's background (set by the link): where the things of her own story are named
    static final Set<String> HABIT_TRIGGERS = Set.of("player_spoke", "heartbeat", "pack_remark", "step_done", "search_done", "place_entered");

    String habitNote(String trigger) {
        if (!HABIT_TRIGGERS.contains(trigger) || snap == null || !snap.recruited) return "";
        String lifeText = life != null ? life.render() : "";
        return Voice.habitNote(new ArrayList<>(ownLines), trigger.equals("player_spoke") ? lastHeardText : "",
            Voice.storyWords(story, lifeText));
    }

    void converse(String line, double now) {
        if (line.startsWith("You: ")) remember(ownLines, line.substring(5), Voice.HABIT_LINES);
        if (conversation.size() == 8) memory.addRelationship(conversation.peekFirst(), now, 1.0);
        remember(conversation, line, 8);
        conversationVersion++;
        lastConverseAt = now;
    }

    void maybeCall(double now) {
        if (snap == null || gameStale || announcedNoBody) return;
        // The start (2026-11-28): shut in and alone she has no one to talk to; while the choice window is up
        // only his name gets an answer (the window shows it).
        if (snap.phase.equals("trapped")) return;
        if (snap.phase.equals("choice") && !"story".equals(pendingTrigger)) return;
        if (retry != null && now >= (Double) retry[0] && !snap.recruited && !answersBeforeJoining((String) retry[1])) retry = null;
        if (retry != null && now >= (Double) retry[0]) {
            String trigger = (String) retry[1];
            int attempt = (Integer) retry[2];
            retry = null;
            startCall(trigger, now, attempt);
            return;
        }
        if (heartbeatS != 0 && pendingTrigger == null && now - lastCall >= heartbeatS) {
            // Asleep, no check-ins: she has nothing to decide, and each one was a chance to talk in her sleep.
            if ((interp.news || !events.isEmpty()) && (snap == null || !snap.asleep)) {
                pendingTrigger = "heartbeat";
                pendingSince = now - EVENT_DEBOUNCE_S;
            } else {
                lastCall = now;
            }
        }
        // Before she is with him (2026-11-29) she says nothing of her own: her scripted lines carry the start. What
        // happened is still told at her next call.
        if (pendingTrigger != null && !snap.recruited && !answersBeforeJoining(pendingTrigger)) {
            pendingTrigger = null;
            lastCall = now;
        }
        if (pendingTrigger == null || now - pendingSince < EVENT_DEBOUNCE_S) return;
        // A check-in queued while she was up, and she fell asleep before it went (2026-12-11: a line in her sleep).
        if (pendingTrigger.equals("heartbeat") && snap != null && snap.asleep) {
            pendingTrigger = null;
            lastCall = now;
            return;
        }
        if (inFlight != 0 && !pendingTrigger.equals("player_spoke")) return;
        startCall(pendingTrigger, now, 0);
        pendingTrigger = null;
    }

    /** Story moments she answers before she is with him: his name in the choice window, and his no. */
    static final Set<String> STORY_ANSWERS = Set.of("named", "declined", "back_seen", "back_out");   // back: she said nothing when he came back (2026-12-14)

    /** Before she joins him: his own words, and his answers in the choice window. */
    boolean answersBeforeJoining(String trigger) {
        return "player_spoke".equals(trigger) || ("story".equals(trigger) && STORY_ANSWERS.contains(storyKind));
    }

    boolean maySpeak(String trigger, double now) {
        if (trigger.equals("step_nearly_done")) return false;
        if (snap != null && snap.asleep && !trigger.equals("player_spoke")) return false;   // asleep she says nothing; his words wake her
        if (ANSWER_LINES.contains(trigger)) return true;
        if (now - lastSaid < SAY_COOLDOWN_S) return false;
        boolean busy = snap != null && (!snap.reflex.isEmpty() || snap.fighting);
        if ((trigger.equals("reflex_fired") || trigger.equals("threat_new")) && busy && now - lastDanger < FIGHT_COMMENT_S) return false;
        // Two danger events a second apart each got a line ("I'm backing off!" twice, 2026-11-27): the next call
        // starts before the first one's line is said, so a danger line holds the turn from its call's start.
        if (DANGER_LINES.contains(trigger)) return now - lastDanger >= DANGER_GAP_S;
        return remarkAllowed(now);
    }

    /** A slow, safe stretch with him: she may pass the time talking (2026-12-08: the lore as pep talk when
     *  nothing is happening). Never in danger, during the start, or soon after either of them spoke. */
    boolean quietMoment(double now) {
        if (remarkGap == null || snap == null || Lore.active == null) return false;
        // normal talk (a remark every 90 s): every ~4 minutes at most; chatty: every 2
        if (now - lastChatInvite < Math.max(CHAT_INVITE_MIN_S, 2.5 * remarkGap) || now - lastSaid < Math.max(60.0, remarkGap)) return false;
        if (lastHeardAt != null && now - lastHeardAt < QUIET_AFTER_PLAYER_S) return false;
        if (!snap.recruited || !snap.phase.isEmpty() || snap.asleep || !"up".equals(snap.down)) return false;
        if (snap.fighting || snap.defending || !snap.reflex.isEmpty() || snap.unlocatedZombies > 0 || snap.bleeding) return false;
        for (Body.Entity e : snap.entities) {
            if ("Z".equals(e.kind) && Math.hypot(e.x - snap.x, e.y - snap.y) < QUIET_ZOMBIE_TILES) return false;
        }
        return true;
    }

    static final double CHAT_INVITE_MIN_S = 120.0, QUIET_AFTER_PLAYER_S = 45.0, QUIET_ZOMBIE_TILES = 25.0;

    boolean remarkAllowed(double now) {
        return remarkGap != null && now - lastRemark >= remarkGap;
    }

    boolean isRemark(String trigger) {
        return !ANSWER_LINES.contains(trigger) && !DANGER_LINES.contains(trigger);
    }

    void startCall(String trigger, double now, int attempt) {
        boolean longTerm = memory.wantsLongTerm(now, trigger.equals("player_spoke"));
        String mem = memory.render(now, longTerm);
        if (library != null && snap != null) {
            List<String> parts = new ArrayList<>();
            String digest = library.digest(snap, now);
            if (!digest.isEmpty()) parts.add(digest);
            String own = life != null ? life.render() : "";
            if (!own.isEmpty()) parts.add(own);
            if (!snap.packFacts.isBlank()) parts.add("True in this world now:\n" + snap.packFacts);
            if (!mem.isEmpty()) parts.add(mem);
            mem = String.join("\n", parts);
        }
        List<String> told = new ArrayList<>(events);
        if (trigger.equals("heartbeat")) {
            if (quietMoment(now)) {
                lastChatInvite = now;
                told.add("(no one spoke, and it's quiet and safe right now. If you feel like it, pass the time with him the"
                    + " way people do on a slow stretch: a small memory of home, a bit of Knox gossip, something from the news"
                    + " or a rumour you heard, a worry, or a question about him. Something you haven't said before. One or two"
                    + " plain sentences, not a speech or a news report. Or leave say empty and keep quiet. Start no new job"
                    + " unless something new calls for it.)");
            } else if (remarkAllowed(now) && now - lastSaid >= SAY_COOLDOWN_S) {
                told.add("(no one spoke: this is a quiet check-in. Leave say empty unless something above is "
                    + "new and worth a word to the player, and start no new job unless something new calls for it.)");
            } else {
                told.add("(no one spoke: this is a quiet check-in. Leave say empty: you spoke up not long ago. "
                    + "Start no new job unless something new calls for it.)");
            }
        } else if (trigger.equals("threat_new") || trigger.equals("zombie_heard")) {
            told.add("(a zombie is getting close to him while he is busy: warn him plainly in a few words, the way a friend"
                + " would, like \"Hey. Zombie. Careful.\" No directions, no distances. Start no search or pick-up now.)");
        } else if (trigger.equals("own_work")) {
            told.add("(your own work just came out poorly, as above: say a few words about it, your way, and carry on with"
                + " what comes next in your plan.)");
        } else if (trigger.equals("step_short")) {
            told.add("(a step ended with less than he asked for, as above: tell him in a few words what you got and why it"
                + " stopped. Do not start the same step again unless the reason is one you can put right first."
                + (shortLeft.isEmpty() ? ""
                : " The rest of your plan was not started: " + shortLeft + ". Go by what he asked: if the rest still makes"
                + " sense with what you got, plan it again now; if he made it depend on getting all of it, or it makes no"
                + " sense now, leave it and tell him so.") + ")");
        }
        String habit = habitNote(trigger);
        if (!habit.isEmpty()) told.add("(" + habit + ")");
        String user = interp.render(executor.describe(now), told, new ArrayList<>(conversation), mem, now);
        List<String> sent = events;
        events = new ArrayList<>();
        lastCall = now;
        inFlight++;
        callId++;
        int id = callId;
        if (streams && maySpeak(trigger, now)) {
            speakingCall = id;
            if (isRemark(trigger)) lastRemark = now;
            if (DANGER_LINES.contains(trigger)) lastDanger = now;
            if (!ANSWER_LINES.contains(trigger)) lastSaid = now;   // holds the turn: the next call starts before this line is said
        }
        int gen = generation;
        Double heard = heardAt;
        // The text as built; for a female player it goes out with she/her (Pronouns), marked here so the log tells.
        if (playerFemale) log.write("prompt", "trigger", trigger, "attempt", (long) attempt, "chars", (long) user.length(), "female", true, "text", user);
        else log.write("prompt", "trigger", trigger, "attempt", (long) attempt, "chars", (long) user.length(), "text", user);
        dispatch.accept(() -> call(gen, trigger, user, heard, attempt, sent, id));
    }

    void noticeInsisting(String text, double now) {
        double saidAt = (Double) lastOrder[0];
        String before = (String) lastOrder[1];
        boolean similar = Search.ratio(before.toLowerCase(), text.toLowerCase()) >= REPEAT_SIMILARITY;
        insisting = now - saidAt <= REPEAT_WINDOW_S && similar;
        lastOrder = new Object[]{now, text};
    }

    void maybeQuickLine(double now) {
        if (quickLineDue == null || now < quickLineDue) return;
        quickLineDue = null;
        double heard = heardAt != null ? heardAt : now;
        if (speechStartedAt >= heard - QUICK_LINE_AFTER_S || snap == null || !snap.alive || gameStale) return;
        if (!snap.reflex.isEmpty()) {
            String line = quickLines.pick(snap.reflex);
            if (line != null) {
                speak(line, now);
                converse("You: " + line, now);
            }
        } else if (inFlight != 0 && now - thoughtAloudAt >= THINKING_GAP_S) {
            thoughtAloudAt = now;
            thinkAloud("thinking", now);
        }
    }

    /** Her words as said: no tile counts, his name not on every line (Voice; any model, 2026-12-08). */
    String voiced(String text) {
        String first = snap == null || snap.playerName.isEmpty() ? "" : Py.split(snap.playerName).get(0);
        String said = Voice.lessName(Voice.plain(text), first, recentLines);
        return answeringCall ? Voice.dropHere(said) : said;
    }

    void thinkAloud(String kind, double now) {
        String line = quickLines.pick(kind);
        if (line != null) speak(line, now);
    }

    void speak(String line, double now) {
        speak(line, now, true);
    }

    /**
     * final: the whole line, which goes over her head at once in pieces (2026-12-14: shown while it streamed, the
     * bubble showed the line and then its pieces again). Partial lines only stream into her chat box.
     */
    void speak(String line, double now, boolean whole) {
        if (whole && (!line.equals(bubbled) || now - bubbledAt > 5.0)) {
            body.bubble(line);
            bubbled = line;
            bubbledAt = now;
        }
        if (!line.startsWith(spokenText) || spokenText.isEmpty()) {
            spokenText = "";
            speechNextWordAt = now;
            speechStartedAt = now;
        }
        speechTarget = line;
        lastSaid = now;
    }

    void showPartialSpeech(double now) {
        Object[] p;
        while ((p = partials.poll()) != null) {
            int id = (Integer) p[0];
            String soFar = (String) p[1];
            String face = p.length > 2 ? (String) p[2] : "";
            if (id == speakingCall && !face.isEmpty() && id != facedCall && !Py.strip(soFar).isEmpty()) {
                body.face(face);   // her face changes as she starts the line
                facedCall = id;
            }
            if (id == speakingCall && soFar.contains(" ")) {
                String upTo = answeringCall ? Voice.wholeSentences(soFar) : Py.rpartition(soFar, " ")[0];
                String ready = voiced(interp.spoken(upTo, true));
                if (!ready.isEmpty() && (ready.length() > speechTarget.length() || !ready.startsWith(speechTarget))) speak(ready, now, false);
            }
        }
        if (spokenText.equals(speechTarget) || now < speechNextWordAt) return;
        List<String> target = Py.split(speechTarget);
        int shown = Py.split(spokenText).size();
        spokenText = String.join(" ", target.subList(0, Math.min(shown + 1, target.size())));
        body.say(spokenText);
        speechNextWordAt = now + 1.0 / SPOKEN_WORDS_PER_S;
    }

    void call(int gen, String trigger, String user, Double heard, int attempt, List<String> sent, int id) {
        long started = System.nanoTime();
        Decision d = new Decision();
        d.generation = gen;
        d.trigger = trigger;
        d.promptChars = user.length();
        d.heardAt = heard;
        d.attempt = attempt;
        d.events = sent;
        d.callId = id;
        try {
            Llm.Reply reply = streams
                ? llm.complete(Pronouns.of(system, playerFemale, null), Pronouns.of(user, playerFemale, playerName), null, false,
                    soFar -> partials.add(new Object[]{id, Llm.spokenSoFar(soFar), Llm.faceSoFar(soFar)}))
                : llm.complete(Pronouns.of(system, playerFemale, null), Pronouns.of(user, playerFemale, playerName), null, false, null);
            d.text = reply.text();
            d.promptTokens = reply.promptTokens();
            d.completionTokens = reply.completionTokens();
            d.cachedTokens = reply.cachedTokens();
            d.cost = reply.cost();
        } catch (Llm.LLMError exc) {
            d.error = exc.getMessage();
        } catch (Exception exc) {
            Log.error("brain", "LLM call crashed: " + exc);
            d.error = exc.getClass().getSimpleName() + ": " + exc.getMessage();
        }
        d.latencyS = (System.nanoTime() - started) / 1e9;
        results.add(d);
    }

    Map<String, Object> record(Decision d, boolean stale) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("trigger", d.trigger);
        r.put("latency_s", Py.round(d.latencyS, 2));
        r.put("prompt_chars", (long) d.promptChars);
        r.put("prompt_tokens", d.promptTokens);
        r.put("completion_tokens", d.completionTokens);
        r.put("attempt", (long) d.attempt);
        r.put("cached_tokens", d.cachedTokens);
        r.put("cost", d.cost);
        r.put("raw", d.text);
        r.put("error", d.error);
        r.put("stale", stale);
        return r;
    }

    void onDecision(Decision d) {
        inFlight--;
        double now = now();
        boolean stale = d.generation != generation;
        Map<String, Object> rec = record(d, stale);
        if (stale) {
            Log.info("brain", "dropped out-of-date reply (" + Py.f(d.latencyS, 1) + " s)");
            log.write("decision", "outcome", "stale", "**", rec);
            sayLateAnswer(d, now);
            return;
        }
        if (d.error != null) {
            onLlmError(d, rec, now);
            return;
        }
        Plan plan = interp.validate(d.text);
        for (String why : plan.rejections) {
            Log.warn("brain", "rejected: " + why);
            for (String m : body.modules()) {
                if (why.startsWith(m + ": target gone")) {
                    events.add(why.replace(": target gone", " failed: target gone"));
                    break;
                }
            }
        }
        if (!plan.usable()) {
            fallBack(d, rec, plan, now);
            return;
        }
        if (!plan.lookup.isEmpty() && d.trigger.equals("player_spoke") && lookupsLeft > 0 && library != null) {
            lookUp(plan, d, rec, now);
            return;
        }
        if (d.trigger.equals("player_spoke") && d.attempt == 0 && guessesAmount(plan)) {
            // He asked for several and named no amount, and she picked one (2026-12-17: "saw the logs" became 1,
            // 4 or all of them; "make sure she asks what they actually mean"). The rule is in her instructions; where
            // she guesses all the same, she is asked once more, to put the question to him.
            Log.info("brain", "craft: an amount he did not give; asking her again, to ask him how many");
            log.write("decision", "outcome", "retry_amount", "**", rec);
            List<String> next = new ArrayList<>(d.events);
            next.addAll(events);
            next.add("(he asked for several and named no amount: do not pick one. Ask him how many, one short question,"
                + " with no craft step in this reply)");
            events = next;
            startCall(d.trigger, now, LLM_RETRIES);
            return;
        }
        if (!plan.rejections.isEmpty() && d.trigger.equals("player_spoke")) {
            Set<String> dropped = new LinkedHashSet<>();
            for (String why : plan.rejections) dropped.add(Py.split(why, ":").get(0));
            for (Step s : plan.steps) dropped.remove(s.module);
            // Jobs and hand-overs too (2026-11-26: "scrub the graffiti off" lost its clean step to a wrong target and
            // she only started it at the next quiet check-in).
            dropped.removeIf(m -> !WORK_STEPS.contains(m) && !JOB_STEPS.contains(m) && !RETRY_TOO.contains(m));
            if (!dropped.isEmpty() && d.attempt != 0) {
                // Asked again and the step he wanted is dropped again: her line was written as if it ran ("Got it."
                // with the sleeping bag still on the roof, 2026-12-20). The line is not spoken; the failure is
                // told to her as any failed step is, and what she says next is about that.
                Log.info("brain", "a step the player asked for was dropped twice; her line is withheld: " + plan.rejections);
                plan.say = "";
                String first = plan.rejections.get(0);
                addEvent(Py.split(first, ":").get(0) + " failed:" + first.substring(first.indexOf(':') + 1)
                    + ". It did not happen: nothing was done or picked up. Tell him so, and why", "step_failed");
            }
            if (!dropped.isEmpty() && d.attempt == 0) {
                Log.info("brain", "a step the player asked for was dropped; asking again: " + plan.rejections);
                log.write("decision", "outcome", "retry_rejected", "rejections", plan.rejections, "**", rec);
                tally("partly_rejected", plan.rejections);
                List<String> next = new ArrayList<>(d.events);
                next.addAll(events);
                next.add(rejectionNote(plan.rejections, false));
                events = next;
                startCall(d.trigger, now, LLM_RETRIES);
                return;
            }
        }
        if (!plan.rejections.isEmpty()) events.add(rejectionNote(plan.rejections, false));
        tally("ok", plan.rejections);
        apply(plan, d, rec, now, "ok");
    }

    void sayLateAnswer(Decision d, double now) {
        if (!d.trigger.equals("player_spoke") || d.error != null || d.heardAt == null || snap == null || !snap.alive
                || gameStale || announcedNoBody) {
            return;
        }
        if (answeredAt >= d.heardAt) return;
        Plan plan = interp.validate(d.text);
        String say = !plan.say.isEmpty() ? interp.spoken(plan.say, false) : "";
        if (!say.isEmpty()) {
            speak(say, now);
            answeredAt = now;
            remember(recentLines, say, 6);
            converse("You: " + say, now);
        }
    }

    void lookUp(Plan plan, Decision d, Map<String, Object> rec, double now) {
        lookupsLeft--;
        thinkAloud("recalling", now);
        List<String> found = library.lookup(plan.lookup, snap, now, "You looked up \"" + plan.lookup + "\"");
        List<String> reference = new ArrayList<>(heardReference);
        reference.addAll(found);
        interp.reference = reference;
        List<String> next = new ArrayList<>(d.events);
        next.addAll(events);
        events = next;
        log.write("decision", "outcome", "lookup", "lookup", plan.lookup, "found", found, "**", rec);
        tally("ok", plan.rejections);
        Log.info("brain", "lookup " + Py.repr(plan.lookup) + ": " + found.size() + " lines");
        startCall(d.trigger, now, 0);
    }

    // The player is told when her brain gets no answer from its model (2026-12-22, before release: with a refused
    // key she stood silent and nothing on screen said why). After this many failed calls in a row; one good
    // reply clears it.
    private static final int TROUBLE_AFTER = 3;
    private int failedRun;
    public volatile String llmTrouble = "";

    static String troubleOf(String error) {
        String e = error == null ? "" : error;
        String low = e.toLowerCase();
        if (e.contains("HTTP 401") || e.contains("HTTP 403") || low.contains("api key not valid") || low.contains("valid api key"))
            return "the API key was refused";
        if (e.contains("HTTP 402") || low.contains("insufficient_quota") || low.contains("credit balance") || low.contains("no credits")) return "the API account is out of credit";
        if (e.contains("HTTP 429")) return "the model is rate-limited right now";
        if (e.contains("HTTP 404") || low.contains("invalid model") || low.contains("valid model") || low.contains("model names are")) return "the model name was not found";
        if (e.contains("HTTP 5")) return "the model service is failing right now";
        return "no answer from the model";
    }

    void tally(String outcome, List<String> rejections) {
        if (outcome.equals("llm_error")) {
            failedRun++;
        } else {
            failedRun = 0;
            llmTrouble = "";
        }
        health.merge("decisions", 1, Integer::sum);
        if (outcome.equals("fallback")) health.merge("fallback", 1, Integer::sum);
        else if (outcome.equals("llm_error")) health.merge("llm_error", 1, Integer::sum);
        else if (!rejections.isEmpty()) health.merge("partly_rejected", 1, Integer::sum);
        else health.merge("clean", 1, Integer::sum);
        for (String why : rejections) rejectionReasons.merge(reasonKind(why), 1, Integer::sum);
        if (health.get("decisions") % HEALTH_EVERY == 0) {
            double rate = 1 - (double) health.get("clean") / health.get("decisions");
            Log.info("brain", "reply health: " + health + ", not clean " + Py.f0(rate * 100) + "%");
            List<Map.Entry<String, Integer>> top = new ArrayList<>(rejectionReasons.entrySet());
            top.sort((a, b) -> Integer.compare(b.getValue(), a.getValue()));
            List<Object> topList = new ArrayList<>();
            for (Map.Entry<String, Integer> e : top.subList(0, Math.min(5, top.size()))) topList.add(List.of(e.getKey(), (long) e.getValue()));
            Map<String, Object> fields = new LinkedHashMap<>();
            for (Map.Entry<String, Integer> e : health.entrySet()) fields.put(e.getKey(), (long) e.getValue());
            log.write("health", "**", fields, "not_clean_rate", Py.round(rate, 3), "prompt_chars", (long) system.length(), "top_reasons", topList);
        }
    }

    void onLlmError(Decision d, Map<String, Object> rec, double now) {
        Log.warn("brain", "LLM failed after " + Py.f(d.latencyS, 1) + " s: " + d.error);
        log.write("decision", "outcome", "llm_error", "**", rec);
        tally("llm_error", List.of());
        if (failedRun >= TROUBLE_AFTER) llmTrouble = troubleOf(d.error);
        List<String> next = new ArrayList<>(d.events);
        next.addAll(events);
        events = next;
        if (d.attempt < LLM_RETRIES) {
            retry = new Object[]{now + LLM_RETRY_DELAY_S * (d.attempt + 1), d.trigger, d.attempt + 1};
        } else if (d.trigger.equals("player_spoke") && !profile.troubleLine.isEmpty()) {
            body.say(profile.troubleLine);
        }
    }

    void fallBack(Decision d, Map<String, Object> rec, Plan plan, double now) {
        Log.warn("brain", "no usable plan, falling back to follow");
        report(executor.setPlan(Contract.fallbackPlan(), now));
        log.write("decision", "outcome", "fallback", "rejections", plan.rejections, "**", rec);
        tally("fallback", plan.rejections);
        if (d.attempt > 0 && d.trigger.equals("player_spoke")) {
            thinkAloud("stuck", now);
            answeredAt = now;
        }
        if (d.attempt == 0) {
            List<String> next = new ArrayList<>(d.events);
            next.addAll(events);
            next.add(rejectionNote(plan.rejections, true));
            events = next;
            startCall(d.trigger, now, LLM_RETRIES);
        }
    }

    void apply(Plan plan, Decision d, Map<String, Object> rec, double now, String outcome) {
        boolean early = d.trigger.equals("step_nearly_done");
        boolean streamed = d.callId != 0 && d.callId == speakingCall;
        boolean repeated = false;
        if (!plan.say.isEmpty() && !d.trigger.equals("player_spoke")) {
            for (String line : recentLines) {
                if (Search.ratio(plan.say.toLowerCase(), line.toLowerCase()) >= 0.75) {
                    repeated = true;
                    break;
                }
            }
        }
        if (d.trigger.equals("step_failed") && lastFailCount >= 2) repeated = true;   // the same failure again: no new line
        plan.say = voiced(interp.spoken(plan.say, false));
        String tic = Voice.tic(plan.say);
        if (!tic.isEmpty()) {
            rec.put("tic", tic);
            Log.info("brain", "voice tic (" + tic + "): " + plan.say);
        }
        if (!repeated && !d.trigger.equals("player_spoke") && voiceHistory.repeats(plan.say)) {
            repeated = true;
            Log.info("brain", "not said again (said in an earlier game): " + plan.say);
        }
        if (!plan.say.isEmpty() && !d.trigger.equals("player_spoke") && plan.anchor == null && plan.remember.isEmpty()
                && CLAIMS_TO_REMEMBER.matcher(plan.say).find()) {
            Log.info("brain", "dropped a claim to remember with nothing kept: " + plan.say);
            plan.say = "";
        }
        if (d.trigger.equals("player_spoke") && !plan.cue.isEmpty()) {
            boolean taken = executor.signal(plan.cue, now);
            Log.info("brain", "she reads his line as the signal '" + plan.cue + "'" + (taken ? "" : " (no mission waits for it)"));
            rec.put("cue", plan.cue);
        }
        if (d.trigger.equals("player_spoke") && !plan.felt.isEmpty()) body.felt(plan.felt);
        if (!plan.gesture.isEmpty()) body.gesture(plan.gesture);
        // He asked her along while she waited about, and she said yes (2026-11-28).
        if (plan.join && snap != null && snap.phase.equals("waiting")) body.join();
        if (plan.routine != null && d.trigger.equals("player_spoke")) {
            body.setRoutine(plan.routine);
            Log.info("brain", "routine: " + plan.routine);
        }
        if (!plan.say.isEmpty() && !repeated && (streamed || maySpeak(d.trigger, now))) {
            if (isRemark(d.trigger)) lastRemark = now;
            if (DANGER_LINES.contains(d.trigger)) lastDanger = now;
            if (!plan.face.isEmpty() && d.callId != facedCall) body.face(plan.face);
            speak(plan.say, now);
            if (plan.shout) body.shout();
            answeredAt = now;
            remember(recentLines, plan.say, 6);
            voiceHistory.add(plan.say);
            converse("You: " + plan.say, now);
        }
        if (streamed) speakingCall = 0;
        if (d.trigger.equals("player_spoke")) answeringCall = false;
        // Her own life she may make up while talking, on any turn (a quiet-moment story too): kept with this world.
        plan.remember.removeIf(item -> {
            if (!"me".equals(item.get("kind"))) return false;
            if (life != null) life.add((String) item.getOrDefault("title", ""), (String) item.get("text"),
                (String) item.getOrDefault("replaces", ""));
            return true;
        });
        if (d.trigger.equals("player_spoke")) {
            for (Map<String, Object> item : plan.remember) {
                memory.remember((String) item.get("kind"), (String) item.get("text"), REMEMBER_IMPORTANCE.get((String) item.get("kind")), 0,
                    (String) item.getOrDefault("title", ""), (String) item.getOrDefault("replaces", ""));
            }
        }
        if (plan.anchor != null && d.trigger.equals("player_spoke")) events.add(interp.defineAnchor(plan.anchor));
        // Her journal only when told it is time or when he asked lately: after a failed haul she wrote a second
        // entry of the day nobody asked for (2026-11-26).
        if (!d.trigger.equals("journal_due") && !d.trigger.equals("player_spoke")
                && (lastHeardAt == null || now - lastHeardAt > JOURNAL_ASKED_S)
                && plan.steps.removeIf(s -> s.module.equals("journal"))) {
            Log.info("brain", "dropped a journal entry nobody asked for");
        }
        if (d.trigger.equals("player_spoke") && !plan.steps.isEmpty() && JOB_STEPS.contains(plan.steps.get(0).module)
                && plan.steps.get(0).sameWork(executor.lastDone) && executor.lastDoneAt >= now - d.latencyS - 1.0
                && executor.current == null) {
            // He spoke while she was on a job, the reply carried that job on word for word, and the job finished
            // before the reply came: started again, she sat down to write the page she had just written (the author's
            // playthrough, 2026-12-16, the journal). Anything different, he asked for.
            Log.info("brain", "dropped " + plan.steps.get(0).module + " from his reply: the same work finished while it was on its way");
            plan.steps.remove(0);
        }
        boolean held = holdBackFor(plan, d);
        boolean busy = snap != null && (!snap.reflex.isEmpty() || snap.fighting);
        if (d.trigger.equals("step_blocked")
                || (!d.trigger.equals("player_spoke") && body instanceof NativeBody nb && nb.walkBlocked())) {
            // A walk with no way through yet keeps trying (the body slows its tries): the note is for
            // saying so, not for giving up. She dropped "go inside and wait" for follow at once
            // (2026-11-14); only the player changes the order.
        } else if (d.trigger.equals("reflex_fired") || (busy && !d.trigger.equals("player_spoke"))) {
            // her reflexes own the tactics: unless the player asks, the brain only comments
        } else if (!d.trigger.equals("player_spoke") && executor.current != null && JOB_STEPS.contains(executor.current.module)
                && !plan.steps.isEmpty() && plan.steps.get(0).module.equals(executor.current.module)) {
            // The job she is on, planned again by an event (2026-12-14: "cook the mutton" 3 s into a cook stopped
            // it with the mutton in the oven): it runs on; only his words start it over.
            Log.info("brain", "kept " + executor.current.module + ": planned again by " + d.trigger);
        } else if (missionRunning() && !MISSION_REPLANS.contains(d.trigger)) {
            // a mission is code's to run
        } else if (!d.trigger.equals("player_spoke") && !plan.steps.isEmpty() && plan.steps.get(0).module.equals(lastJobEnded)
                && lastJobEndedAt >= now - d.latencyS - 1.0
                && (executor.current == null || !executor.current.module.equals(lastJobEnded))) {
            // Asked while the job ran, this reply carried it on; it came after the job ended and would start it again
            // (2026-11-26: a second "kill the hen" with no hen left).
            Log.info("brain", "dropped a restart of " + lastJobEnded + ": it ended while this reply was on its way");
        } else if (d.trigger.equals("heartbeat") && executor.current != null && JOB_STEPS.contains(executor.current.module)
                && !plan.steps.isEmpty() && List.of("follow", "wait").contains(plan.steps.get(0).module)) {
            // A quiet check-in does not end a job the player gave her: one answered "follow" while she was letting
            // the ewe go, and the job stopped with nothing done (2026-11-26). His words or a real event still can.
            Log.info("brain", "kept " + executor.current.module + ": a quiet check-in planned only " + plan.steps.get(0).module);
        } else if (!d.trigger.equals("player_spoke") && snap != null && snap.riding.equals("seated") && !plan.steps.isEmpty()
                && !Executor.STANDING.contains(plan.steps.get(0).module)) {
            // Riding with him, she stays in her seat unless he says otherwise (2026-12-16: a fight step planned
            // on an alert took her out of the car on the road). Her line still goes out.
            Log.info("brain", "dropped " + plan.steps.get(0).describe() + ": she rides with him and stays in the car");
        } else if (snap != null && snap.riding.equals("seated") && heDrives(snap) && !plan.steps.isEmpty()
                && farOnFoot(plan.steps.get(0), snap)) {
            // He drives them there: a far place he names is not hers to walk to (2026-12-29: told in his car they would
            // go home for something, she got out to walk there, hundreds of tiles). Near ones still get her out
            // ("check that shop"). Her line still goes out.
            Log.info("brain", "dropped " + plan.steps.get(0).describe() + ": he drives them there, she stays in her seat");
        } else if (!d.trigger.equals("player_spoke") && executor.ahead && executor.current == null && plan.steps.size() == 1
                && (plan.steps.get(0).module.equals("wait") || plan.steps.get(0).module.equals("rest"))) {
            // Sent ahead and there, she is already holding the place for him: a wait of her own choosing changes
            // nothing, and as an order it would keep her there when he catches up (test save, 2026-12-16).
            Log.info("brain", "dropped " + plan.steps.get(0).describe() + ": she is already there, holding it till he catches up");
        } else if (d.trigger.equals("heartbeat") && roams(plan)) {
            // A quiet check-in starts no trip of her own (2026-12-16: sent into one house, she set off for the
            // next one 16 s after she got in, without a word, while he looted the first).
            Log.info("brain", "dropped " + plan.steps.get(0).describe() + ": a quiet check-in starts no trip of her own");
        } else if (!d.trigger.equals("player_spoke") && (dropsLate(plan, d, now) || dropsAll(plan, now))) {
            // every step was one that keeps failing: nothing new to start
        } else if (plan.steps.isEmpty()) {
            // only named a place, or kept the mission
        } else if (early) {
            if (d.trigger.equals("player_spoke")) for (Step step : plan.steps) step.asked = true;
            report(executor.appendPlan(plan, now));
        } else {
            if (d.trigger.equals("player_spoke") && !plan.steps.isEmpty() && body instanceof NativeBody nb
                    && (insisting || held || !plan.steps.get(0).sameWork(executor.current))) {
                nb.prioritize(ORDER_HOLD_S, insisting);
            }
            if (d.trigger.equals("player_spoke")) for (Step step : plan.steps) step.asked = true;
            report(executor.setPlan(plan, now));
        }
        Double total = d.heardAt != null ? now - d.heardAt : null;
        List<String> parts = new ArrayList<>();
        for (Step s : plan.steps) parts.add(s.describe());
        String summary = String.join(" -> ", parts);
        Log.info("brain", "plan (" + Py.f(d.latencyS, 1) + " s): " + summary + " | say: " + plan.say);
        log.write("decision", "outcome", outcome, "plan", summary, "say", plan.say, "memory_note", plan.memoryNote,
            "rejections", plan.rejections, "heard_to_plan_s", total != null ? Py.round(total, 2) : null, "**", rec);
        if (d.trigger.equals("player_spoke")) heardAt = null;
    }

    static final Set<String> ROAM_STEPS = Set.of("move_to", "move_dir", "loot_container", "force_open", "forage");
    static final double ROAM_TILES = 10.0;

    /** A plan that would take her off somewhere away from the player: a walk, a search or a break-in beyond 10 tiles of him. */
    boolean roams(Plan plan) {
        if (plan.steps.isEmpty() || snap == null) return false;
        Step first = plan.steps.get(0);
        if (!ROAM_STEPS.contains(first.module) || first.sameWork(executor.current)) return false;
        if (first.module.equals("move_dir") || first.module.equals("forage")) return true;
        Body.ModuleCall call = interp.resolve(first);
        if (call == null || call.x == null || call.y == null) return false;
        return Math.hypot(call.x - snap.playerX, call.y - snap.playerY) > ROAM_TILES;
    }

    boolean missionRunning() {
        Plan mission = executor.mission;
        return mission != null && mission.mission && executor.current != null;
    }

    void maybeCompact() {
        if (!memory.needsCompaction()) return;
        memory.compacting = true;
        dispatch.accept(() -> {
            memory.compacting = false;
            memory.compact((sys, user) -> {
                try {
                    return llm.complete(Pronouns.of(sys, playerFemale, null), Pronouns.of(user, playerFemale, playerName), null, true, null).text();
                } catch (Llm.LLMError e) {
                    throw new RuntimeException(e.getMessage());
                }
            });
            log.write("compaction", "facts", memory.facts);
        });
    }
}
