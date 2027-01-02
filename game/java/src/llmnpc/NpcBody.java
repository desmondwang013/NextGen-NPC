package llmnpc;

import java.util.ArrayList;
import java.util.List;
import me.zed_0xff.zombie_buddy.Exposer;
import zombie.GameTime;
import zombie.ai.AIBrainPlayerControlVars;
import zombie.ai.states.IdleState;
import zombie.ai.states.PlayerHitReactionState;
import zombie.ai.states.SwipeStatePlayer;
import zombie.characters.skills.PerkFactory;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.characters.IsoZombie;
import zombie.characters.CheatType;
import zombie.characters.BodyDamage.BodyPart;import zombie.characters.SurvivorDesc;
import zombie.characters.component.AIComponent;
import zombie.core.skinnedmodel.advancedanimation.AnimEvent;
import zombie.core.skinnedmodel.advancedanimation.AnimLayer;
import zombie.core.skinnedmodel.animation.AnimationTrack;
import zombie.inventory.InventoryItem;
import zombie.inventory.types.HandWeapon;import zombie.iso.IsoGridSquare;
import zombie.iso.IsoObject;
import zombie.iso.objects.IsoWindow;
import zombie.iso.objects.IsoWorldInventoryObject;
import zombie.iso.Vector2;
import zombie.iso.IsoMovingObject;
import zombie.iso.BuildingDef;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.sprite.IsoReticle;
import zombie.iso.sprite.IsoReticleMode;
import zombie.pathfind.PathFindBehavior2;

/**
 * The NPC's body: a real IsoPlayer with no keyboard behind it.
 *
 * The engine already supports this. An IsoPlayer with an AIComponent skips
 * keyboard input, and it is not in IsoPlayer.players, so it is never mistaken
 * for the user. Movement comes from animation root motion, which only plays
 * while AIComponent's justMoved is set, so this class sets that every update.
 */
@Exposer.LuaClass
public class NpcBody extends IsoPlayer {
    private static final float FOLLOW_STOP_TILES = 2.0f;
    private static final float FOLLOW_START_TILES = 3.0f;
    private static final float FOLLOW_RUN_START_TILES = 5.0f;
    private static final float FOLLOW_RUN_STOP_TILES = 3.0f;
    // In real seconds: update() runs once a frame, and the frame rate varies.
    private static final float REPATH_GRACE_SECONDS = 0.35f;
    private static final float FOLLOW_REPATH_SECONDS = 0.5f;
    private static final float RETRY_SECONDS = 1.0f;
    private static final float FOLLOW_REPATH_TILES = 1.0f;
    private static final int MAX_WALK_RETRIES = 2;
    // A walk with no way through after the quick retries (a shut door, a fence): she keeps asking for
    // a way, less and less often, and goes once one opens (2026-11-13: the player may open it).
    private static final float WAY_RETRY_FIRST_SECONDS = 5f;
    private static final float WAY_RETRY_MOST_SECONDS = 60f;
    private static final float WAY_WAIT_MOST_SECONDS = 600f;
    // Waiting for a way she is not a statue facing the door (2026-11-13): she looks about, now
    // and then strolls a few steps near where she got stuck, and sits once the next try is a while
    // off; hungry or thirsty, her care eats or drinks meanwhile. She stands up for each try.
    private static final float IDLE_LOOK_MIN_SECONDS = 3f;
    private static final float IDLE_LOOK_MAX_SECONDS = 7f;
    private static final float IDLE_SIT_AFTER_SECONDS = 12f;
    private static final float IDLE_SIT_LEFT_SECONDS = 20f;
    private static final float IDLE_STROLL_SECONDS = 15f;
    private static final int IDLE_STROLL_TILES = 3;
    private static final int MAX_REPORTED_ZOMBIES = 30;
    // Shared view (2026-11-14): with the player this close on her floor, the zombies he can see
    // count as known to her too, for her talk and for fights he orders; never for her reflexes. The
    // zombie banging behind a door 3 tiles off was in his view, not hers ("I don't see anything").
    private static final float SHARE_TILES = 12f;
    private static final float ORDERED_FIGHT_TILES = 30.0f;
    private static final float DEFEND_TRIGGER_TILES = 2.5f;
    private static final float DEFEND_CHASE_TILES = 4.0f;
    private static final float FIGHT_REPATH_SECONDS = 0.4f;
    private static final float BARE_HANDS_REACH_TILES = 0.9f;
    private static final float STOMP_REACH_TILES = 0.55f;
    private static final float STANDING_THREAT_EXTRA_TILES = 1.0f;
    // From recordings of the player fighting: swings start near 1.9 tiles, the nearest
    // standing zombie is kept about 2 tiles off, and only two inside 2 tiles makes them run.
    private static final float KITE_PRESSURE_TILES = 2.0f;
    private static final float BACK_OFF_TILES = 2.0f;
    private static final float ENGAGE_TILES = 5.0f;        // a lone zombie this close: she goes to it
    private static final float BUNCH_HOLD_SLACK_TILES = 2.0f;  // backed off a group: she holds this far past ENGAGE_TILES
    private static final float GUARD_TILES = 8.0f;         // defending: more standing this close, she holds and waits
    private static final float GUARD_SECONDS = 5.0f;       // ... unless it has not come closer in this long
    private static final float GUARD_PROGRESS_TILES = 0.5f;
    private static final float LONE_LEAD_TILES = 1.5f;     // the next zombie this far behind: take the first alone
    private static final float BUNCHED_LEAD_TILES = 1.0f;  // closer behind than this: bunched, back off
    private static final float REPATH_TILES = 1.0f;
    private static final float WINDUP_LEAD_TILES = 0.65f;          // bat: 1.25 reach + 0.65 = the player's 1.9
    private static final float WINDUP_LEAD_BACKING_TILES = 0.45f;  // walking backwards she gives ground meanwhile
    private static final float BOXED_SECONDS = 2.0f;               // a way back that goes nowhere: fight here this long
    private static final float BACK_CHECK_SECONDS = 0.8f;
    private static final float BACK_MIN_PROGRESS_TILES = 0.15f;
    private static final float FINISH_DOWNED_TILES = 1.5f;         // a downed zombie this close ...
    private static final float FINISH_SAFE_TILES = 3.5f;           // ... with no standing one nearer than this: finish it
    private static final float FINISH_REACH_TILES = 6.0f;          // with none standing close, she goes to finish downed ones this far off
    private static final float CAUGHT_TILES = 1.0f;
    private static final float CAUGHT_SECONDS = 3.0f;
    private static final int BREAK_ZOMBIES = 3;              // standing within 2 tiles before she runs to get clear
    private static final int NIMBLE_LEVEL = 3;               // walking backwards with the bat up gets faster with Nimble
    private static final float TURN_WALKING = 2.0f;          // engine defaults 1.0 walking, 0.8 running
    private static final float TURN_RUNNING = 1.6f;
    private static final float BREAK_RUN_TILES = 6.0f;
    private static final float BREAK_MAX_SECONDS = 5.0f;
    private static final float GUN_BREAK_RUN_TILES = 12.0f;  // with a gun she runs twice as far before turning to shoot
    private static final float GUN_BREAK_MAX_SECONDS = 9.0f;
    private static final float GUN_HOLD_TILES = 16.0f;       // with a gun, a standing one this close keeps the fight going; she holds for it
    private static final float STALL_MOVE_TILES = 0.3f;
    private static final float STALL_SECONDS = 3.0f;
    private static final float STALL_WATCH_SECONDS = 4.0f;  // defending, she watches a group that has stopped this long
    // Patience (2026-11-13): backing off from a bunch for this long, she goes once at the
    // nearest and fights it (until it is down, two swings, or CHARGE_MOST_SECONDS), then her usual
    // fighting goes on. More of them closing in meanwhile ends the charge at once.
    private static final float PATIENCE_SECONDS = 9.0f;
    private float patienceSeconds = PATIENCE_SECONDS;   // tests may shorten it (setPatienceForTests)
    private static final float CHARGE_MOST_SECONDS = 5.0f;
    private static final int CHARGE_SWINGS = 2;
    private static final float DRAW_TILES = 2.5f;
    private static final float SWING_STUCK_SECONDS = 1.0f;
    private static final float EMPTY_SWIPE_SECONDS = 1.5f;   // in the swing state with nothing playing
    private static final int BACK_LOOK_TILES = 4;            // how far ahead she judges open floor when backing
    private static final float REACH_SPOT_MARGIN = 0.15f;    // a spot beside a wedged zombie, this inside her reach
    private static final int MAX_REACH_SPOTS = 3;            // spots tried before she leaves it for a while
    private static final float FOCUS_SLACK_TILES = 1.0f;     // a chosen target is kept until things change this much
    private static final float APPROACH_RAISE_EXTRA_TILES = 0.5f;  // walking up, the bat goes up this far before swing range
    private static final float WHIFF_STILL_TILES = 0.3f;     // a zombie that moved less than this did not dodge
    private static final float STEP_IN_TILES = 0.1f;         // a still one is hit from this far inside her reach
    private static final int WHIFFS_TO_MOVE = 2;             // misses on a still zombie before she tries elsewhere
    private static final float IGNORE_RELEASE_TILES = 1.0f;  // a left zombie that moves this far is taken on again
    private static final float GUN_SHOVE_REACH_TILES = 1.0f; // with a gun, the melee rules use shove reach
    private static final float GUN_MIN_TILES = 2.0f;         // closer than this she shoves instead of shooting
    private static final float GUN_RANGE_TILES = 8.0f;       // gun's walk-to-finish reach, and her range with no gun data
    private static final float AIM_CHEST_FLOORS = 0.4f;      // where on a standing body she aims, as a part of a floor's height (the chest)
    private static final float AIM_LYING_FLOORS = 0.06f;     // and on one lying down
    private static final float GUN_PAST_SIGHT_TILES = 2.0f;  // she shoots this far past the gun's best range (vanilla: about -9% to hit)
    private static final float BROKE_FROM_MEMORY_SECONDS = 8.0f; // she keeps a zombie she ran from in mind this long unseen
    private static final float RUN_AGAIN_SECONDS = 30.0f;    // a second run from the same zombie this soon: running is not working
    private static final int RUNS_BEFORE_STAND = 2;
    private static final float RUN_SAME_PLACE_TILES = 4.0f;  // runs starting this close together count as the same          // ... after this many runs she stands and fights it
    private static final float STILL_HOLD_SECONDS = 3.0f;    // one out of range not closing in this long: she goes to range
    private static final float STILL_PROGRESS_TILES = 0.5f;  // ... closing in means at least this much nearer
    private static final float GUN_SETTLE_SECONDS = 1.0f;    // aim held this long before each shot
    private static final double AIM_DRIFT_RADIANS = Math.toRadians(12); // target moved this far across: half the aim lost
    private static final float RELOAD_SECONDS = 2.0f;        // vanilla magazine insert is about 1.5 s
    private static final float OPEN_BOX_SECONDS = 1.5f;      // tearing a box of rounds open first
    private static final float RELOAD_START_TILES = 2.0f;    // she starts a reload with none standing closer
    private static final float RELOAD_KEEP_AWAY_TILES = 5.0f; // reloading, she walks away from any standing this close
    private static final float RELOAD_WALK_TILES = 4.0f;     // ... this far at a time
    private static final float RELOAD_REPATH_SECONDS = 1.0f;
    private static final float RACK_SECONDS = 1.0f;
    private static final float LOF_SIDESTEP_SECONDS = 0.6f;   // the player in her line this long: she steps aside
    private static final float SIDESTEP_TILES = 1.5f;          // vanilla's rack animation is about this long
    private static final float RELOAD_ABORT_TILES = 1.5f;    // one this close stops a reload
    private static final float GUN_CLEAR_TILES = 1.5f;       // the player this close to her line of fire: hold
    private static final float GUN_DANGER_TILES = 7.5f;      // the author: one breaking into this takes her sights
    private static final float GUN_CLOSE_THREAT_TILES = 3.0f; // ... as does one this close that will reach her first
    private static final double GUN_ALIGN_DEGREES = 5.0;     // her real facing this close to the target before the aim counts
    private static final double GUN_ALIGN_LOOSE_DEGREES = 12.0; // ... or this close after trying for a while
    private static final float GUN_ALIGN_PATIENCE_SECONDS = 2.0f;
    private static final float GUN_TARGET_HALF_WIDTH = 0.3f;    // tiles either side of a zombie's middle that still hit
    private static final float GUN_SETTLE_FULL_TILES = 6.0f;    // the full aim time from this far out
    private static final float GUN_QUICK_TILES = 3.0f;          // ... down to the quick one this close
    private static final float GUN_QUICK_SETTLE_FRACTION = 0.35f;
    private static final float AIM_AHEAD_TILES = 6.0f;       // nothing to aim at: her aiming point is this far ahead
    private static final float GUN_FINISH_SAFE_TILES = 5.0f; // with a gun, a downed one is finished only with no standing one this close
    private static final int BACK_MIN_OPEN_TILES = 2;        // a way back needs at least this much
    private static final double BACK_MIN_AWAYNESS = -0.1;    // up to just past sideways, never towards them
    private static final double BACK_AWAY_WEIGHT = 2.5;      // straight away is worth this many open tiles
    private static final float FACE_TOLERANCE_COS = 0.985f;   // about 10 degrees
    private static final float AWARE_TILES = 4.0f;
    private static final int MAX_FIGHT_PATH_FAILURES = 3;
    private static final float SURROUNDED_TILES = 2.5f;
    private static final int SURROUNDED_ZOMBIES = 3;
    private static final float LOW_HEALTH = 40.0f;
    private static final float LOW_HEALTH_DANGER_TILES = 5.0f;
    private static final float FLEE_DISTANCE_TILES = 14.0f;
    private static final float FLEE_SAFE_TILES = 10.0f;
    private static final float FLEE_LIMIT_SECONDS = 30.0f;
    private static final float FLEE_REPATH_NEAR_TILES = 5.0f;   // a new flee route only this close to the old one's end
    private static final float RUN_GRACE_SECONDS = 1.0f;        // running, she keeps her stride while a route is found
    private static final float BREAK_TURN_TILES = 1.5f;         // this near the end of a run she turns into backing off
    private static final float BACK_CHAIN_TILES = 0.7f;         // this near the end of a way back, the next one starts
    private static final float AIM_LOWER_EXTRA_TILES = 2.0f;    // bat lowered only this far past where it went up
    private static final float SAME_FLOOR_GAP = 0.75f;          // height difference still counted as her floor (stairs)
    private static final int ESCAPE_CLEAR_TILES = 2;            // a run's first tiles must be open ...
    private static final float ESCAPE_DANGER_TILES = 3.0f;      // ... and not towards a zombie this close
    private static final float ESCAPE_MAX_COS = 0.5f;           // within 60 degrees of it
    private static final float FLEE_REPATH_SECONDS = 1.5f;
    private static final float FLEE_TURN_RADIANS = (float) (Math.PI / 4);
    private static final int MAX_FLEE_PATH_FAILURES = 8;
    private static final float BANDAGE_SAFE_TILES = 4.0f;
    private static final float URGENT_RUN_TILES = 6.0f;
    private static final float URGENT_SECONDS_TO_LIVE = 60.0f;
    private static final float SAFE_AFTER_SECONDS = 12.0f;
    private static final float DRAIN_SAMPLE_SECONDS = 1.0f;
    private static final float CRITICAL_HEALTH = 25.0f;
    private static final float DESPERATE_HEALTH = 15.0f;
    private static final float CRITICAL_ZOMBIE_TILES = 2.0f;
    private static final float PINNED_TILES = 1.5f;
    private static final float BLOCKING_TILES = 1.0f;
    private static final float RULE_THREAT_TILES = 2.0f;        // this close she defends herself whatever the rules
    private static final float PLAYER_LEAVING_TILES = 3.0f;
    private static final float CROWD_TILES = 10.0f;
    private static final int RETREAT_ENTER = 6;
    private static final int RETREAT_LEAVE = 3;
    private static final int FLEE_ENTER = 30;   // zombies after her or the player
    private static final int FLEE_LEAVE = 24;
    private static final float STANCE_HOLD_SECONDS = 5.0f;
    private static final float RETREAT_PRESSURE_TILES = 1.8f;
    private static final int RETREAT_MAX_ATTACKERS = 2;
    private static final int MAX_RETREAT_PATH_FAILURES = 6;
    private static final float REGROUP_SECONDS = 4.0f;
    private static final float REGROUP_LEAVE_TILES = 12.0f;
    private static final float BANDAGE_SECONDS = 3.0f;
    private static final float LOOT_OPEN_SECONDS = 1.2f;    // opening and looking in
    private static final float LOOT_ITEM_SECONDS = 0.5f;    // each item taken
    private static final int LOOT_MOST_ITEMS = 20;
    private int lootCountMost = LOOT_MOST_ITEMS;   // a pick-up of "one of them" takes that many
    private static final float LOOT_REACH_TILES = 1.6f;
    private static final float TREAT_REACH_TILES = 1.5f;
    private static final float BASE_BANDAGE_LIFE = 0.5f;
    private static final float NO_DAMAGE_GIVE_UP_SECONDS = 8.0f;
    private static final float IGNORE_TARGET_SECONDS = 10.0f;

    private final AIBrainPlayerControlVars vars;
    private boolean walking;
    private boolean wantRun;
    private boolean catchingUp;
    private boolean fighting;
    private boolean defending;
    private boolean foughtAny;
    private boolean walkOrder;
    private boolean hitting;
    private boolean strafing;
    private boolean backing;          // walking a short path backwards, facing the zombie
    private boolean loneTarget;       // the nearest zombie is far enough ahead of the rest to take alone
    private boolean breakingContact;  // turned and running to get clear, then she fights again
    private float breakSeconds;
    private float caughtSeconds;
    private float boxedSeconds;       // her way back went nowhere: she fights where she stands meanwhile
    private float guardGap = Float.MAX_VALUE;   // holding for the next one: how close it has come
    private float guardSeconds;
    private double fleeHeading = Double.NaN;   // the way she is running, kept when no zombie is in sight
    private boolean aimRaised;                 // bat up in a fight; lowered only well past where it went up
    private float backCheckX;
    private float backCheckY;
    private float backCheckSeconds;
    private IsoZombie stallTarget;    // the front of a bunched group, watched for whether it still comes
    private float stallX;
    private float stallY;
    private float stallSeconds;
    private float backedSeconds;      // how long she has been backing off in this fight (patience)
    private IsoZombie chargeTarget;   // the one she goes at when her patience runs out
    private float chargeSeconds;
    private int chargeCrowd;          // standing zombies near her when the charge began
    private int chargeSwings;
    private boolean chargeSwinging;
    private int backFailures;
    private float swingStuckSeconds;
    private int swingsUnstuck;
    private float emptySwipeSeconds;
    private int lastBackIndex = -1;
    private IsoZombie approachTarget;     // the standing zombie she is walking to
    private IsoZombie brokeFrom;          // the zombie she last ran from, kept in mind once behind her
    private float brokeFromUnseen;
    private float runFromX, runFromY;     // where her latest runs started, how many, and when
    private int runsFromIt;
    private float sinceRun = Float.MAX_VALUE;
    private IsoZombie holdTarget;         // out of range, held for: is it closing in?
    private float holdGap;
    private float holdSeconds;
    private IsoZombie finishing;          // the downed one she chose to finish, kept against flicking
    private IsoZombie swingTarget;        // what her last swing was at, to see whether it landed
    private float swingTargetHealth;
    private float swingTargetX;
    private float swingTargetY;
    private boolean swingWasShove;
    private boolean wasSwinging;
    private int whiffs;
    private float ignoredX;               // where a left zombie was, to see when it gets free
    private float ignoredY;
    private IsoZombie aimTarget;          // the zombie her gun is on
    private IsoMovingObject lookTarget;   // the last thing she turned to face, for her aiming point
    private String fightBranch = "-";     // for tests: which part of her steering ran this frame
    private float facingAsked = 999;      // for tests: the facing her own code last set, in degrees
    private float alignSeconds;           // how long her real facing has been off the target
    private float blockedSeconds;         // how long the player has been in her line of fire
    private boolean sidestepping;         // stepping aside for a clear shot, still aiming
    private float aimSettleSeconds;
    private double aimBearing;
    private String holdReason = "-";      // for tests: why her gun did not fire this frame
    private int shotsFired;
    private int gunHits;
    private boolean reloading;
    private float reloadSeconds;
    private boolean racking;              // clearing a jam, as vanilla's ISRackFirearm
    private float rackSeconds;
    private int routeRequests;            // for tests: how often she asks for a route to a zombie ...
    private int routeFailures;            // ... and how often a route fails
    private IsoZombie spotFor;            // ... and the one whose reach spots she is trying
    private int spotsTried;
    private int lastBackIndexCandidate = -1;
    private int emptySwipesCleared;
    private long bandageSound;
    private boolean stompNeeded;
    private boolean fleeing;
    private boolean fleeOrdered;
    private boolean treating;
    // Looting a container or picking up what lies on a square: what, the tags, how far along.
    private boolean looting;
    private String lootKey = "";
    private List<String> lootTags = NpcHands.DEFAULT_TAGS;
    private IsoGridSquare lootSpot;
    private final List<IsoGridSquare> lootSpotsTried = new ArrayList<>();
    private boolean lootAnimating;
    private float lootSeconds;
    private final List<String> lootTaken = new ArrayList<>();
    private boolean lootNoRoom;
    private boolean lootInside;          // "inside:1": a bag lying on the ground is searched where it lies
    private String lootHeavy = "";       // what was too heavy to add, with the weights, for her report
    private String lootReport = "";
    private String lootPhase = "";
    // A dead body ("k" key) is searched like a container; found once, kept while it lies there.
    private zombie.iso.objects.IsoDeadBody lootBody;
    // A vehicle ("v" key): its parts with containers, nearest first, one at a time; doors she opened
    // (closed again at the end), what she left, how many parts were shut by a locked door.
    private zombie.vehicles.BaseVehicle lootVehicle;
    private final List<Integer> vehicleParts = new ArrayList<>();
    private int vehiclePart = -1;
    private final List<zombie.vehicles.VehiclePart> doorsOpened = new ArrayList<>();
    private final List<InventoryItem> vehicleLeft = new ArrayList<>();
    private final List<String> vehicleLocked = new ArrayList<>();
    private int vehicleOpened;
    private int vehicleWalks;
    // What she last searched for in each container: "tags|items left|when". The same search again
    // with nothing changed is answered at once (she went through two cupboards twice in one plan).
    private final java.util.Map<String, String> recentLoots = new java.util.HashMap<>();
    private static final long RECENT_LOOT_MS = 300_000;
    // Searching a building (key "b<id>"): its containers on her floor, nearest first, one after
    // another, until one gives her something. Asked "any medicine in here?" in a clinic she could
    // see one bin; the rest were in rooms out of sight (2026-11-08).
    private boolean sweeping;
    private long sweepBuilding;
    private IsoObject sweepBox;
    private final java.util.Set<IsoObject> sweepVisited = new java.util.HashSet<>();
    private final List<InventoryItem> sweepLeft = new ArrayList<>();
    private int sweepSearched;
    private int sweepUnreachable;
    private static final int SWEEP_MOST_BOXES = 40;
    private static final int SWEEP_MOST_UNREACHABLE = 4;
    // What is left in what she opened, listed whole up to this many kinds: at 8 a Gas Can hid in
    // "and 2 more" and she told the player she saw none (test, 2026-11-08).
    private static final int LOOT_LIST_MOST = 30;
    private static final float STICKY_TARGET_TILES = 0.6f;   // another must be this much nearer to take her eyes
    private IsoZombie stickyStanding;

    /** Logs each change of what her looting is doing, for tests. */
    private void lootStep(String phase) {
        if (!phase.equals(lootPhase)) {
            lootPhase = phase;
            System.out.println("[LLMNPC] loot step: " + phase);
        }
    }
    private boolean bandagingReflex;
    private boolean treatAnimating;
    private float pathlessSeconds;
    private int stalls;
    private float repathIn;
    private float retryIn;
    private float wayRetry;       // the wait before the next try for a blocked walk, doubling
    private float wayWaited;      // how long this walk has waited for a way so far
    private boolean strolling;    // a few idle steps while waiting for a way (lastResult stays "blocked")
    // Into a locked building through a window (2026-11-14): a walk to a place inside a building that
    // finds no way in goes round its windows on her floor, nearest first; an unlocked one she opens and
    // climbs through, then walks on inside. Locked, boarded or glass-edged ones she leaves; she breaks none.
    private boolean windowing;
    private zombie.iso.objects.IsoWindow windowAt;
    private IsoGridSquare windowOutside;
    private int windowPhase;          // 0 walking to it, 1 opening, 2 climbing
    private float windowSeconds;
    private BuildingDef windowBuilding;
    private final java.util.Set<zombie.iso.objects.IsoWindow> windowsTried = new java.util.HashSet<>();
    // Following him into a building she has no door into (he climbed in, or locked it behind him): the same
    // window round, then back to following. A building whose windows all failed is not tried again until
    // he is in another one or the follow order is given again.
    private boolean windowFollow;
    private BuildingDef windowFollowGaveUp;
    private static final float WINDOW_STEP_SECONDS = 8f;
    // A window on the way (2026-12-14: she never chose a window, even when the door was all the way round):
    // when climbing through one saves her clearly more than walking round, she takes it. Open ones as they are,
    // closed ones opened (a locked one only from inside), smashed ones cleared of glass first.
    private boolean windowShortcut;
    private IsoGridSquare windowFar;
    private long shortcutCheckedAt;
    private static final float SHORTCUT_SAVES_TILES = 8f;
    private static final float SHORTCUT_MOST_SHARE = 0.7f;
    private static final int SHORTCUT_SEARCH_TILES = 10;
    // Last resort (2026-12-14): every way in tried and none works, she breaks a window; never one of home
    // while she is following him.
    private boolean windowSmash;
    // Prying a locked door or window open with a crowbar (42.22 ISForceOpen), only when ordered: the
    // brain offers it and does it on the player's yes (2026-11-14). Loud; can break the window
    // or the crowbar. Each attempt is the vanilla roll, on the animation's ForceOpenAttempt event.
    private boolean forcing;
    private IsoObject forceTarget;
    private float forceSeconds;
    private int forceWalks;
    private static final float FORCE_MOST_SECONDS = 30f;
    // Ladders (42.22): the pathfinder does not route over them, so following the player to another
    // floor with no stairs path, she takes the ladder nearest him: walks to it, climbs up or down
    // (vanilla ISClimbLadderAction), then follows on.
    private IsoObject ladder;
    private IsoGridSquare ladderFrom;
    private float ladderFromX, ladderFromY;
    private boolean ladderDown;
    private int ladderPhase;          // 0 walking to it, 1 at it, 2 climbing
    private float ladderSeconds;
    private float ladderStartZ;
    private boolean ladderForWalk;    // a move_to to another floor (else following him)
    private int ladderWalks;          // walks to its foot; a fight cutting one short is not a failure
    private final java.util.Set<IsoObject> laddersTried = new java.util.HashSet<>();
    private static final int LADDER_SEARCH_TILES = 20;
    private static final float LADDER_CLIMB_MOST_SECONDS = 20f;
    private float idleSeconds;    // since the last try for a way
    private float idleLookIn;
    private float idleStrollIn = IDLE_STROLL_SECONDS;
    private float idleAnchorX = Float.NaN, idleAnchorY;
    private final java.util.Random idleRandom = new java.util.Random();
    private int failures;
    private float goalX;
    private float goalY;
    private float goalZ;
    private IsoGameCharacter followTarget;
    private IsoZombie lastTarget;
    private IsoZombie ignoredTarget;
    // Mission rules (docs/cognition-conditions-missions.md 5.3), sent by the brain with each order.
    private boolean holdFire;             // no shots at all
    private float[] targetArea;           // x1, y1, x2, y2, end-exclusive: only zombies inside are targets
    private boolean guardOrder;           // an ordered fight that waits for them when none is in sight (a mission's fight phase)
    private float lastTargetHealth;
    private float noDamageSeconds;
    private float ignoredSeconds;
    private float fleeSeconds;
    private float fleeTurn;
    private float treatSeconds;
    private int bandagedNow;          // bandages put on in this treat order (none: there was nothing to bandage)
    private float calmSeconds;
    private float drainPerSecond;
    private float healthSample = -1;
    private float sampleIn;
    private float orderHoldSeconds;
    private int stance;                  // 0 normal, 1 fight and retreat, 2 flee
    private float stanceSeconds;
    private boolean cornered;
    private float regroupSeconds;
    private double retreatHeading = Double.NaN;
    private double retreatBlocked = Double.NaN;
    private boolean orderInsisted;
    private IsoGameCharacter patient;
    private String lastResult = "none";
    private String resumeResult = "none";
    private String lastError = "";

    private NpcBody(SurvivorDesc desc, int x, int y, int z) {
        super(IsoWorld.instance.currentCell, desc, x, y, z);
        setNpc(true);
        vars = getECSComponent(AIComponent.class).getHumanControlVars();
        setSceneCulled(false);
        setBlockMovement(false);
    }

    /**
     * Test helper: makes a player unharmed and unseen, so a test watches only her.
     * Lua cannot reach the forced setters, and the plain ones need a debug role.
     */
    public static void protectForTests(IsoPlayer player, boolean on) {
        testCheats = true;   // so the flags below can be changed; see TestCheats
        player.getCheats().set(CheatType.GOD_MODE, on);
        player.getCheats().set(CheatType.INVISIBLE, on);
        testCheats = on;
    }

    /** Read by the TestCheats patch: only a test turns it on. */
    public static volatile boolean testCheats;

    public static NpcBody spawn(SurvivorDesc desc, double x, double y, double z) {
        NpcBody body = new NpcBody(desc, (int) x, (int) y, (int) z);
        if (desc.getForename() != null && !desc.getForename().isBlank()) username = desc.getForename();
        body.setUsername(username);
        if (OWN_SLOT) {
            body.playerIndex = SLOT;
        }
        System.out.println("[LLMNPC] her player slot: " + body.getIndex());
        return body;
    }

    /**
     * Her own loaded piece of the world (NpcWorld), asked for by the bridge every tick with the option's value:
     * "off", "joining" or "in". With it "in", the ground under her stays loaded however far the user goes.
     */
    public String ownArea(boolean wanted) {
        return NpcWorld.tick(this, wanted);
    }

    /** For tests: NpcWorld's state, where she stands and who "the current player" is. */
    public String ownAreaState() {
        return NpcWorld.state() + " square=" + (getCurrentSquare() != null) + " slot=" + playerIndex
            + " instance=" + (IsoPlayer.getInstance() == this ? "her" : "him");
    }

    /** For tests: the engine methods whose reads were swapped. */
    /** Her viewer (NpcView): a live picture of her in a window, wherever she is. "ok" or why not. */
    public String view(boolean on) {
        return on ? NpcView.open(this) : NpcView.close("closed");
    }

    public void viewRect(int x, int y, int w, int h) {
        NpcView.rect(x, y, w, h);
    }

    public void viewDraw(int x, int y, int w, int h) {
        NpcView.draw(x, y, w, h);
    }

    public String viewSet(String key, float value) {
        return NpcView.set(key, value);
    }

    public String viewState() {
        return NpcView.state();
    }

    /** For tests: one more game method on the swap list ("ok" or why not). */
    public String swapMore(String owner, String mode, String method) {
        return NpcWorld.swapMore(owner, mode, method);
    }

    public String ownAreaMethods() {
        return NpcWorld.swappedMethods();
    }

    /**
     * Experiment (2026-11-04, the opt-in pseudo slot): her own player slot number while the
     * player count stays 1, so the screen never splits. Code that reads a slot's mouse,
     * keys or reticle then finds an unused slot instead of the user's. False puts her back
     * on slot 0, shared with the user.
     */
    private static final boolean OWN_SLOT = true;
    private static final int SLOT = 3;

    /**
     * Her own username. Mods keep per-character progress by username, and the engine's
     * default ("Bob") is also the single-player character's, so the two shared, and
     * wiped, each other's progress (Traits As Skills).
     */
    /** Her username in the game: her forename (her pack's or card's name), set when her body is made. */
    private static volatile String username = "Survivor";
    private static final String CHARACTER_FILE = "llmnpc_character.bin";

    private static java.io.File characterFile() {
        return new java.io.File(zombie.ZomboidFileSystem.instance.getFileNameInCurrentSave(CHARACTER_FILE));
    }

    private static java.lang.reflect.Field xpOwner;
    private static boolean xpPatchBroken;

    /**
     * Called from NpcXp before any AddXP. For her short forms (perk, amount[, noMultiplier
     * [, haloText]]), which the engine drops for anyone but a local player: does what the
     * engine does for a local player and returns true to skip the original. Otherwise false.
     * Never throws.
     */
    public static boolean addXpForHer(Object xp, Object[] args) {
        if (xpPatchBroken || args == null || args.length < 2 || args.length > 4
                || !(args[0] instanceof PerkFactory.Perk perk) || !(args[1] instanceof Float amount)) {
            return false;
        }
        try {
            if (xpOwner == null) {
                xpOwner = IsoGameCharacter.XP.class.getDeclaredField("chr");
                xpOwner.setAccessible(true);
            }
            if (!(xpOwner.get(xp) instanceof NpcBody)) {
                return false;
            }
            boolean noMultiplier = args.length >= 3 && Boolean.TRUE.equals(args[2]);
            boolean haloText = args.length == 4 && Boolean.TRUE.equals(args[3]);
            ((IsoGameCharacter.XP) xp).AddXP(perk, amount, true, !noMultiplier, false, haloText);
            return true;
        } catch (Throwable exc) {
            xpPatchBroken = true;
            System.out.println("[LLMNPC] XP patch disabled: " + exc);
            return false;
        }
    }

    // She never dies (2026-11-14): her health has a floor, the engine's Kill/die are skipped for her
    // (NoKillForHer, NoDieForHer), and the drag-down by three or more zombies never takes her: the
    // damage of that hit still lands, the instant death does not. Seen: 97 to 71 health in 3 s, then dead.
    static final float HEALTH_FLOOR = 10f;
    private double deathRefusedLogAt = -1e9;

    // Her start (2026-11-30): until she has joined him she is hurt by the herd but never goes down (she lying in
    // the road while the story thanks him was the worry). At the floor her health goes back up to this instead.
    static final float NO_DOWN_HEALTH = 25f;
    private volatile boolean noDown = false;

    public void setNoDown(boolean on) {
        noDown = on;
    }

    public boolean noDown() {
        return noDown;
    }

    /** Called from the Kill/die patches: true (skip it) when it is her; her health goes back to the floor. */
    public static boolean refuseDeathFor(Object who, String how) {
        if (!(who instanceof NpcBody her)) return false;
        try {
            her.keepAlive(how);
        } catch (Throwable exc) {
            System.out.println("[LLMNPC] keeping her alive failed: " + exc);
        }
        return true;
    }

    private void keepAlive(String why) {
        var body = getBodyDamage();
        if (body != null && body.getHealth() < HEALTH_FLOOR) {
            // Her parts too, not only the overall value: the game works that out from them again, and after one
            // very heavy blow it was back at 0 the next frame. Far from him her own area was then given up as a dead
            // one's, nothing updated her any more, and she was gone for good (2026-12-26). The overall value can also
            // be stuck below zero while her parts are whole (2026-11-15); raise() sees to both.
            NpcDowned.raise(body, HEALTH_FLOOR + 1f);
        }
        if (getHealth() <= 0f) setHealth(1f);
        super.setDeathDragDown(false);
        if (noDown && body != null && (down == null || !down.active())) {
            if (body.getHealth() < NO_DOWN_HEALTH) body.AddGeneralHealth(NO_DOWN_HEALTH - Math.max(0f, body.getHealth()));
            if (body.getHealth() < NO_DOWN_HEALTH) body.setOverallBodyHealth(NO_DOWN_HEALTH);
            why = why + ", not down: her start";
        } else if (down != null) {
            down.knockOut(why);
        }
        if ("EndDeath".equals(getHitReaction())) super.setHitReaction("");
        double now = System.nanoTime() / 1e9;
        if (now - deathRefusedLogAt > 10) {
            deathRefusedLogAt = now;
            System.out.println("[LLMNPC] kept her alive (" + why + "), health "
                + String.format("%.0f", body == null ? -1f : body.getHealth()));
        }
    }

    @Override
    public void setDeathDragDown(boolean dragged) {
        super.setDeathDragDown(false);
    }

    private static final double HIT_STUCK_SECONDS = 4.0;
    private double hitSince = -1;
    private int hitEnds;

    /**
     * A zombie that bit her was killed or gone mid-bite: the bite animation, made for a player who dies of it, ends
     * only on its own "finishing" event, and she stood frozen in it, walking on the spot (2026-12-13, test save:
     * hitReaction "Bite" held for minutes). Held past a normal hit with no zombie on her: ended.
     */
    private void endStuckHit() {
        if (!isCurrentState(PlayerHitReactionState.instance())) {
            hitSince = -1;
            hitEnds = 0;
            return;
        }
        double now = System.nanoTime() / 1e9;
        if (hitSince < 0) {
            hitSince = now;
            return;
        }
        if (now - hitSince < HIT_STUCK_SECONDS) return;
        if (getAttackedBy() instanceof IsoZombie z && !z.isDead() && z.getCurrentSquare() != null
            && z.DistToProper(this) < 1.5f) return;
        System.out.println("[LLMNPC] hit reaction (" + getHitReaction() + ") held " + Math.round(now - hitSince)
            + " s with no zombie on her: ended" + (hitEnds > 0 ? " (to idle)" : ""));
        hitSince = -1;
        super.setHitReaction("");
        // First as the animation would end it; still held after that, straight to standing.
        if (hitEnds++ == 0) {
            getActionContext().reportEvent("ActiveAnimFinishing");
        } else {
            changeState(IdleState.instance());
            setIgnoreMovement(false);
        }
    }

    @Override
    public void setHitReaction(String reaction) {
        super.setHitReaction("EndDeath".equals(reaction) ? "" : reaction);
    }

    final NpcDowned down = new NpcDowned(this);

    /** Everything she was doing stops: she is unconscious. */
    void downCancelAll() {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("unconscious");
    }

    /** up, floor, carried, bed or gone (NpcDowned). */
    public String downPhase() {
        return down.phaseName();
    }

    public void downTick(IsoPlayer player) {
        down.tick(player);
    }

    final NpcRide ride = new NpcRide(this);
    // Home jobs: crafting first (NpcJobs, 2026-11-15).
    final NpcJobs jobs = new NpcJobs(this);

    /** "craft <hex words> <count>": make that many of it with the game's own recipe. */
    public void craft(String words, int count) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("crafting");
        jobs.craft(words, count);
    }

    /** "cook [hex word]": raw food she carries onto the nearest working stove or lit fire, out when done. */
    public void cook(String words) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("cooking");
        jobs.cook(words);
    }

    /** As cook, but she leaves once the food is on the heat; a later cook goes back for it. */
    public void cookLeave(String words) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("cooking");
        jobs.cookLeave(words);
    }

    /** "forage <count> <tiles>": look for that many finds around where she stands. */
    public void forage(int count, int tiles) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("foraging");
        jobs.forage(count, tiles);
    }

    // Building for the player (2026-11-16; NpcJobs, LLMNPC_Build.lua). His order, not her brain's: whatever her
    // brain had her doing stays (following him, she follows again after), only a job of her brain's ends.

    /** Walk beside the spot (stands "x,y,z;..."), face (faceX, faceY) and work for maxTicks of the game's clock. */
    public void buildAt(float faceX, float faceY, String stands, float maxTicks, String anim, String varKey, String varValue,
                        String sound) {
        if (looting) endLoot("loot_interrupted");
        if (walking) stopPath(lastResult);
        retryIn = 0;
        jobs.build(faceX, faceY, stands, maxTicks, anim, varKey, varValue, sound);
    }

    /** Painting, wallpapering or plastering a wall for him (LLMNPC_Build): as buildAt, but quiet. */
    public void paintAt(float faceX, float faceY, String stands, float maxTicks, String anim, String sound) {
        if (looting) endLoot("loot_interrupted");
        if (walking) stopPath(lastResult);
        retryIn = 0;
        jobs.build(faceX, faceY, stands, maxTicks, anim, "", "", sound, true);
    }

    /**
     * Her brain's "build" step: like its other steps, it takes over from what she was doing (a walk to bed, a
     * meal); the bridge then takes his list up again. She had planned build then sleep, and lay down first
     * (2026-11-16). One already under way goes on.
     */
    public void buildOrder() {
        if (!"none".equals(jobs.buildPhase())) return;
        // Fetching for his list is part of it: her "build" step must not stop it (2026-11-17, it did).
        if (jobs.job == NpcJobs.Job.FETCH && !"returning".equals(jobs.fetchPhase())) return;
        if (care.asleep()) wakeUp("order");
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("building");
    }

    /** walking, working, ready (the bridge places it now), none. */
    public String buildPhase() {
        return jobs.buildPhase();
    }

    /** Why the last build ended on her side: unreachable, interrupted, stopped, timeout, done, failed. */
    public String buildEnd() {
        return jobs.buildEnd();
    }

    public void buildFinished(boolean ok) {
        jobs.buildFinished(ok);
    }

    /** "" when she can build this recipe with what she has here, else unlearned, skill=..., missing=... */
    public String buildNeeds(zombie.scripting.entity.components.crafting.CraftRecipe recipe) {
        return jobs.buildNeeds(recipe);
    }

    public java.util.ArrayList<zombie.inventory.ItemContainer> jobContainers() {
        return jobs.jobContainers();
    }

    /** Free to start building now: up, awake, on foot, not fighting, fleeing, bandaging or eating. */
    public boolean canBuildNow() {
        return canWorkNow() && jobs.job != NpcJobs.Job.WORK;   // her brain's work first; his list waits
    }

    // Jobs done with the game's own timed actions (LLMNPC_Work.lua, NpcJobs): barricading, chopping, reading...

    /** Free to do the next bit of work now: up, awake, on foot, not fighting, fleeing, bandaging or eating. */
    public boolean canWorkNow() {
        return !isDead() && !down.active() && !care.asleep() && !care.busy() && !fleeing && !inFight() && !treating
            && "none".equals(ride.state()) && getVehicle() == null;
    }

    private boolean holdAim;

    /** Holding a fishing rod out over the water: the game's fishing pose is its aim state with a rod. */
    public void setHoldAim(boolean on) {
        holdAim = on;
    }

    /** Her brain's work step takes over from what she was doing, as its other steps do. */
    public void workOrder(String result) {
        if (care.asleep()) wakeUp("order");
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath(result);
    }

    /** Walk beside the next target (stands "x,y,z;..."; "" where she is): workPhase says when she is there. */
    public void workAt(String stands) {
        if (looting) endLoot("loot_interrupted");
        if (walking) stopPath(lastResult);
        retryIn = 0;
        jobs.workAt(stands);
    }

    /** The bridge started the game's action on her. */
    public void workActing() {
        jobs.workActing();
    }

    public void workDone(String why) {
        jobs.workDone(why);
    }

    /** walking, arrived, acting, idle (the action ended), none (no work: workEnd says why). */
    public String workPhase() {
        return jobs.workPhase();
    }

    public String workEnd() {
        return jobs.workEnd();
    }

    /** His build list (LLMNPC_Build): what a build recipe lacks (null: none) and these items, fetched from the
     * containers nearby before she walks to the spot. fetchPhase says how it went. */
    public void fetchFor(zombie.scripting.entity.components.crafting.CraftRecipe recipe, java.util.ArrayList<InventoryItem> extra,
                         float spotX, float spotY, float spotZ) {
        if (looting) endLoot("loot_interrupted");
        if (walking) stopPath(lastResult);
        retryIn = 0;
        IsoGridSquare spot = spotX < 0 ? null : getCell().getGridSquare((int) spotX, (int) spotY, (int) spotZ);
        jobs.fetchFor(recipe, extra == null ? new java.util.ArrayList<>() : extra, spot);
    }

    /** The containers she may fetch from, nearest first (her floor, her building's other floors, all of HOME when she
     * is at home; the bags in them too): the Lua jobs look for what they lack in these. */
    public java.util.ArrayList<zombie.inventory.ItemContainer> fetchBoxes() {
        return jobs.fetchBoxes(false);
    }

    /** Where things can be put away (sorting, LLMNPC_Work): the same places, the empty containers too, no bags. */
    public java.util.ArrayList<zombie.inventory.ItemContainer> storeBoxes() {
        return jobs.fetchBoxes(true);
    }

    /** The kind she files an item under ("food", "medical", "tool"...), as her search does. */
    public String itemKind(InventoryItem item) {
        return item == null ? "other" : NpcHands.kindOf(item);
    }

    public String fetchPhase() {
        return jobs.fetchPhase();
    }

    public String fetchLacks() {
        return jobs.fetchLacks();
    }

    public boolean fetchHauled() {
        return jobs.fetchHauled();
    }

    public boolean hasFetched() {
        return jobs.hasFetched();
    }

    /** His list is done: what she fetched for it goes back. */
    public void returnFetched() {
        jobs.returnFetched();
    }

    /** Test hook: this recipe made once at once by her crafting job's code, and whether these words find it. */
    public String matchTest(String words) {
        return jobs.matchTest(words);
    }

    public String craftTest(String recipeName, String words) {
        return jobs.craftTest(recipeName, words);
    }

    /** What her job has done so far, for the brain ("made=3,wanted=8,what=Plank"). */
    public String jobReport() {
        return jobs.report();
    }

    /** What a stopped cook of hers left on the heat (NpcJobs.leftCooking), or "". */
    public String leftCooking() {
        return jobs.leftCooking();
    }

    /** none, walking (to a seat), entering, seated, waiting (seated, stays in), exiting. */
    public String rideState() {
        return ride.state();
    }

    /** Why she last could not get in while following him (no_seat, locked, could_not_reach), once. */
    public String rideWhy() {
        return ride.takeWhy();
    }

    // Target highlighting (Phase 4, 2026-11-15): what her step acts on glows for a few seconds, so the
    // player sees what she understood ("that cabinet" -> the cabinet she is going to).
    static final float HIGHLIGHT_SECONDS = 4f;
    private final List<IsoObject> highlighted = new ArrayList<>();
    private float highlightLeft;

    /** "mark <key>": the door, container, item, body or vehicle her step names, outlined for a while. */
    public void highlight(String key) {
        clearHighlight();
        if (key == null || key.isEmpty()) return;
        try {
            if (key.startsWith("d")) {
                IsoObject portal = findPortal(key);
                if (portal != null) highlighted.add(portal);
            } else if (key.startsWith("c") || key.startsWith("o")) {
                IsoObject box = NpcHands.findContainer(getCell(), key);
                if (box != null) highlighted.add(box);
            } else if (key.startsWith("i")) {
                highlighted.addAll(NpcHands.findGround(getCell(), key));
            } else if (key.startsWith("v")) {
                zombie.vehicles.BaseVehicle v = vehicleByKey(key);
                if (v != null) highlighted.add(v);
            }
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] highlight failed: " + exc);
        }
        for (IsoObject o : highlighted) {
            o.setHighlightColor(0.35f, 0.85f, 1.0f, 1.0f);
            o.setHighlighted(true, false);
        }
        highlightLeft = HIGHLIGHT_SECONDS;
    }

    private void clearHighlight() {
        for (IsoObject o : highlighted) o.setHighlighted(false, false);
        highlighted.clear();
    }

    private void watchHighlight() {
        if (highlighted.isEmpty()) return;
        highlightLeft -= frameSeconds();
        if (highlightLeft <= 0) {
            clearHighlight();
        } else {
            for (IsoObject o : highlighted) o.setHighlighted(true, false);   // the game clears some each frame
        }
    }

    // get_in / get_out orders (2026-11-15, riding polish). Results: boarding, then seated (it
    // goes on: she stays in); ride_no_seat, ride_locked, ride_unreachable, ride_gone. getting_out,
    // then got_out; not_in_vehicle.
    private boolean getInOrder, getOutOrder;
    private boolean walkAfterRide;     // a walk ordered while seated: she gets out first, then walks

    /** get_in: walk to a free passenger seat of the vehicle this scan key names, get in, stay in. */
    public void getIn(String key) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        failures = 0;
        zombie.vehicles.BaseVehicle target = vehicleByKey(key);
        if (target == null) {
            stopPath("ride_gone");
            return;
        }
        if (getVehicle() != null && getVehicle() != target) {
            stopPath("ride_other");      // already in another one: get_out first
            return;
        }
        if (!ride.boardOrdered(target)) {
            String why = ride.takeWhy();
            stopPath(why.equals("locked") ? "ride_locked" : "ride_no_seat");
            return;
        }
        getInOrder = true;
        stopPath(ride.state().equals("waiting") ? "seated" : "boarding");
    }

    /** get_out: out of the vehicle she sits in, as soon as it stops; then she holds there. */
    public void getOut() {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        if (!ride.seated()) {
            stopPath("not_in_vehicle");
            return;
        }
        getOutOrder = true;
        ride.leave();
        stopPath("getting_out");
    }

    /** A gas pump (its tile holds piped fuel), for the fuel job in Lua. */
    public boolean isGasPump(zombie.iso.IsoObject object) {
        return object != null && Surroundings.isPump(object);
    }

    /** The vehicle with this key (Surroundings.vehicleKey), or null: also the fuel job's, in Lua. */
    public zombie.vehicles.BaseVehicle vehicleByKey(String key) {
        if (key == null || key.isEmpty()) return null;
        for (zombie.vehicles.BaseVehicle vehicle : getCell().getVehicles()) {
            if (key.equals(Surroundings.vehicleKey(vehicle))) return vehicle;
        }
        return null;
    }

    /** Her get_in order's result, each frame while it runs. */
    private void watchGetIn() {
        if (!getInOrder) return;
        String state = ride.state();
        if (state.equals("walking") || state.equals("entering")) {
            lastResult = "boarding";
        } else if (state.equals("seated") || state.equals("waiting")) {
            lastResult = "seated";
        } else if (state.equals("none")) {
            getInOrder = false;
            String why = ride.takeWhy();
            lastResult = why.equals("locked") ? "ride_locked" : why.equals("no_seat") ? "ride_no_seat" : "ride_unreachable";
        }
    }

    /** NpcRide: she is out, standing beside the vehicle. */
    void gotOutOfVehicle() {
        getInOrder = false;
        if (getOutOrder) {
            getOutOrder = false;
            lastResult = "got_out";
        }
        if (walkAfterRide) {
            walkAfterRide = false;
            if (walkOrder) requestWalk();
        }
    }

    /** An order that needs her on foot: she gets out first (not the follow, wait, get_in ones). */
    private boolean needsFeet() {
        return walkOrder || looting || forcing || fighting || fleeing || treating || care.busy() || jobs.busy();
    }

    /** After a load her saved seat was gone: she stands on a free square clear of the vehicle. */
    void outOfVehicleAfterLoad() {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) return;
        for (int ring = 2; ring <= 5; ring++) {
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dy = -ring; dy <= ring; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    IsoGridSquare spot = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                    if (spot == null || !spot.isFree(false) || spot.getVehicleContainer() != null) continue;
                    setX(spot.getX() + 0.5f);
                    setY(spot.getY() + 0.5f);
                    setLastX(getX());
                    setLastY(getY());
                    setCurrent(spot);
                    return;
                }
            }
        }
    }

    /** Tests only: the player into the driver's seat of the nearest vehicle, repaired, fuelled, running. */
    public static String playerIntoCarForTests() {
        IsoPlayer p = IsoPlayer.players[0];
        if (p == null) return "no player";
        zombie.vehicles.BaseVehicle best = p.getVehicle();
        if (best == null) {
            float bestGap = Float.MAX_VALUE;
            for (zombie.vehicles.BaseVehicle v : p.getCell().getVehicles()) {
                String name = v.getScript() == null ? "" : v.getScript().getName();
                if (v.getMaxPassengers() < 2 || name.contains("Burnt") || name.contains("Smashed")) continue;
                float gap = p.DistTo(v);
                if (gap < bestGap) { bestGap = gap; best = v; }
            }
        }
        if (best == null) return "no vehicle";
        best.repair();
        var tank = best.getPartById("GasTank");
        if (tank != null) tank.setContainerContentAmount(tank.getContainerCapacity());
        best.setHotwired(true);
        if (p.getVehicle() == null) {
            best.enter(0, p);
            best.setCharacterPosition(p, 0, "inside");
            best.playPassengerAnim(0, "idle");
        }
        best.tryStartEngine(true);
        return String.format("in %s at %.0f,%.0f seats %d", best.getScript().getName(), best.getX(), best.getY(), best.getMaxPassengers());
    }

    /** Tests only: the player out of his vehicle. */
    public static String playerOutOfCarForTests() {
        IsoPlayer p = IsoPlayer.players[0];
        zombie.vehicles.BaseVehicle v = p == null ? null : p.getVehicle();
        if (v == null) return "not in a vehicle";
        int seat = v.getSeat(p);
        v.exit(p);
        v.setCharacterPosition(p, seat, "outside");
        return "out";
    }

    /** Tests only: lock or unlock every passenger door (not the driver's) of the player's vehicle, or the nearest. */
    public static String lockPassengerDoorsForTests(boolean lock) {
        IsoPlayer p = IsoPlayer.players[0];
        if (p == null) return "no player";
        zombie.vehicles.BaseVehicle v = p.getVehicle();
        if (v == null) {
            float bestGap = Float.MAX_VALUE;
            for (zombie.vehicles.BaseVehicle c : p.getCell().getVehicles()) {
                float gap = p.DistTo(c);
                if (gap < bestGap) { bestGap = gap; v = c; }
            }
        }
        if (v == null) return "no vehicle";
        int n = 0;
        for (int s = 1; s < v.getMaxPassengers(); s++) {
            var door = v.getPassengerDoor(s);
            if (door != null && door.getDoor() != null) {
                door.getDoor().setLocked(lock);
                n++;
            }
        }
        return (lock ? "locked " : "unlocked ") + n;
    }

    /** Tests only: board the player's vehicle, or the nearest one. */
    public boolean boardForTests() {
        return ride.boardNearestForTests(IsoPlayer.players[0]);
    }

    private IsoGridSquare stepOffTo;
    // Lying on a bed: the asleep pose lies at floor height and sank into the mattress (vanilla's own
    // get-on-bed does the same to the player), so she is held this far above the floor (2026-11-20).
    private static final float ON_MATTRESS = 0.13f;
    private float holdStillSeconds;

    /** Where she steps when she gets out of bed (the spot she got in from). */
    void stepOffBedTo(IsoGridSquare spot) {
        stepOffTo = spot;
    }

    /** The bridge's "Treat Amy": she stands still this long (renewed while treatment goes on). */
    public void holdStill(float seconds) {
        holdStillSeconds = Math.max(holdStillSeconds, seconds);
    }

    private String poseAnim;
    private float poseSeconds;

    /** Plays one of the game's action animations on her, standing still, for a few seconds (a pack's moments: a
     *  hug borrows the box-packing one). Set here rather than from Lua: from Lua her animator never took it. */
    public void pose(String anim, float seconds) {
        endPose();
        poseAnim = anim;
        poseSeconds = seconds;
        holdStill(seconds);
        setHideWeaponModel(true);
        setVariable("PerformingAction", anim);
        setVariable("IsPerformingAnAction", true);
    }

    public void endPose() {
        if (poseAnim == null) return;
        poseAnim = null;
        poseSeconds = 0;
        setHideWeaponModel(false);
        clearVariable("PerformingAction");
        setVariable("IsPerformingAnAction", false);
    }

    /** The player is treating her (the bridge holds her still for it). */
    boolean beingTreated() {
        return holdStillSeconds > 0;
    }

    /** Fast asleep (past the first half hour): talk gets "Zzz" (NpcCare.deepAsleep). */
    public boolean deepAsleep() {
        return care.deepAsleep();
    }

    /** "Wake Amy up", or talked to until she woke: up from the floor or out of bed. */
    public void wakeUp(String why) {
        care.wakeUp(why == null || why.isEmpty() ? "player" : why);
    }

    /** Tests only: her downed animations ("" lie = the old slumped sit). */
    public void setDownPoseForTests(String fall, String lie) {
        NpcDowned.setPoseForTests(fall, lie);
        down.showPoseForTests(lie);
    }

    /** "Help Amy up" (the bridge's timed action, after her bleeding is bandaged). */
    public boolean helpUp() {
        return down.helpUp();
    }

    /** Tests only: her strength back as after a bed rest. */
    public void recoverForTests() {
        down.recovered();
    }

    /** Tests only: asleep on the floor where she stands. */
    public void sleepOnFloorForTests() {
        care.sleepOnFloorForTests();
    }

    /** Tests only: her job as if this many game hours passed with her area unloaded. */
    public void catchUpForTests(double hours) {
        jobs.catchUp(hours);
    }

    /** Weak since she was down, until a rest in a bed. */
    public boolean isWeak() {
        return down.capped();
    }

    /** The bed she lies resting on (the bridge puts her on it); else null. */
    public IsoObject lyingBed() {
        return care.lyingBed();
    }

    /** The bridge could not get her onto that bed: the rest ends and her brain hears it. */
    public void lyingBedFailed() {
        care.lyingBedFailed();
    }

    boolean careBusy() {
        return care.busy();
    }

    void downRecovered() {
        down.recovered();
    }

    /** A rest in the nearest bed (weak after being down; by herself when she came home alone). */
    void restInBed(boolean byItself) {
        if (!byItself) startCareOrder();
        care.orderRestInBed(byItself);
    }

    /** Weak, she limps: the engine's walk-injury value from her feet, at least this. */
    @Override
    protected float getFootInjurySpeedModifier() {
        float own = super.getFootInjurySpeedModifier();
        return down != null && down.capped() && Math.abs(own) < WEAK_LIMP ? WEAK_LIMP : own;
    }

    static final float WEAK_LIMP = 0.6f;

    public static boolean isRealBed(IsoObject o) {
        return NpcDowned.isRealBed(o);
    }

    /** For tests: whether she could lie on this bed, and the facing the game gives it. */
    public static String lyingBedForTests(IsoObject o) {
        return NpcDowned.isLyingBed(o) + " facing=" + zombie.seating.SeatingManager.getInstance().getFacingDirection(o)
            + " building=" + (o.getSquare() == null ? null : o.getSquare().getBuilding());
    }



    public String takeDownOutcome() {
        return down.takeOutcome();
    }

    public String downState() {
        return down.state();
    }

    public void restoreDown(String text) {
        down.restore(text);
    }

    public void setDownHome(double x, double y, double z) {
        down.setHome(x, y, z);
    }

    /** Tests only. */
    public void knockOutForTests() {
        down.knockOut("test");
    }

    /** Tests only: her rest in bed this many hours further on. */
    public void shiftRestForTests(double hours) {
        care.shiftRestForTests(hours);
    }

    /** Tests only: the downed clocks moved on by this many hours. */
    public void shiftDownForTests(double hours) {
        down.shiftForTests(hours);
    }

    private static final String PRIMARY_KEY = "llmnpcPrimaryItem";
    private static final String SECONDARY_KEY = "llmnpcSecondaryItem";

    /** Everything she carries, inside bags and holsters too, in a stable order. */
    private java.util.List<InventoryItem> allItems() {
        return getInventory().getAllRecurse(item -> true);
    }

    /**
     * A hand item as "type#n": the n-th item of that type among everything she carries
     * (a held gun can sit in a worn holster, not the main inventory). Item IDs are new
     * after a load, but the inventory keeps its order.
     */
    private String handItemKey(InventoryItem item) {
        if (item == null) {
            return null;
        }
        int n = 0;
        for (InventoryItem other : allItems()) {
            if (other == item) {
                return item.getFullType() + "#" + n;
            }
            if (other.getFullType().equals(item.getFullType())) {
                n++;
            }
        }
        return null;
    }

    private InventoryItem savedHandItem(String key) {
        if (!(getModData().rawget(key) instanceof String saved) || saved.indexOf('#') < 0) {
            return null;
        }
        String type = saved.substring(0, saved.lastIndexOf('#'));
        int n = Integer.parseInt(saved.substring(saved.lastIndexOf('#') + 1));
        for (InventoryItem item : allItems()) {
            if (item.getFullType().equals(type) && n-- == 0) {
                return item;
            }
        }
        return null;
    }

    /** Test helper: takes away every gun, magazine and round she carries. Returns how many. */
    public int removeTestGuns() {
        int removed = 0;
        for (InventoryItem item : allItems()) {
            // Every weapon, melee too: test after test piled axes, bats and knives into her bag
            // until the load hurt her (heavy load, height test).
            if (item instanceof HandWeapon || "Ammo".equals(item.getDisplayCategory())
                    || "Magazine".equals(item.getDisplayCategory())) {
                if (item == getPrimaryHandItem()) {
                    setPrimaryHandItem(null);
                }
                if (item == getSecondaryHandItem()) {
                    setSecondaryHandItem(null);
                }
                if (item.getContainer() != null) {
                    item.getContainer().Remove(item);
                }
                removed++;
            }
        }
        return removed;
    }

    public static boolean hasSavedCharacter() {
        return characterFile().exists();
    }

    /** After her death: the next spawn is a new character. */
    public static void forgetCharacter() {
        if (!characterFile().delete() && characterFile().exists()) {
            System.out.println("[LLMNPC] could not delete " + characterFile());
        }
    }

    /**
     * Her whole character, in the engine's own player format (as map_p.bin is for the
     * player): look, name, inventory and what she wears and holds, skills and XP, traits,
     * wounds, hunger, fitness, known recipes, read books, and mod data (where mods such as
     * Traits As Skills keep her progress). One file in the current save's folder, written
     * when the game saves.
     */
    public boolean saveCharacter() {
        if (isDead()) {
            return false;
        }
        try {
            // The engine's own hand-item index did not survive a load (a held pistol came
            // back unequipped), so her hands are also noted here. A held item in no container
            // at all (seen with a test-given pistol) would not be saved: it goes in her bag.
            for (InventoryItem held : new InventoryItem[] {getPrimaryHandItem(), getSecondaryHandItem()}) {
                if (held != null && held.getContainer() == null) {
                    getInventory().AddItem(held);
                }
            }
            // A weapon put away while it is calm is saved as held: loaded, she has it, and puts it away again.
            HandWeapon away = getPrimaryHandItem() == null ? care.rested() : null;
            getModData().rawset(PRIMARY_KEY, handItemKey(away != null ? away : getPrimaryHandItem()));
            getModData().rawset(SECONDARY_KEY, handItemKey(away != null && away.isTwoHandWeapon() ? away : getSecondaryHandItem()));
            byte[] bytes;
            synchronized (zombie.iso.SliceY.SliceBufferLock) {
                java.nio.ByteBuffer out = zombie.iso.SliceY.SliceBuffer;
                out.clear();
                out.putInt(IsoWorld.getWorldVersion());
                save(out);
                bytes = java.util.Arrays.copyOf(out.array(), out.position());
            }
            java.io.File file = characterFile();
            if (unreadKept != null && unreadKept.equals(file.getPath()) && file.exists()) return false;   // see setAsideCharacter
            java.io.File temp = new java.io.File(file.getPath() + ".tmp");
            java.nio.file.Files.write(temp.toPath(), bytes);
            java.nio.file.Files.move(temp.toPath(), file.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            return true;
        } catch (Throwable exc) {
            System.out.println("[LLMNPC] saving her character failed: " + exc);
            return false;
        }
    }

    private static volatile String unreadKept;   // a saved character that could be neither read nor moved: not written over

    /**
     * The saved character could not be read: it is kept under another name, so the new one saved after it does
     * not replace the only copy. False when it could not be moved: then nothing is saved over it in this session.
     */
    public boolean setAsideCharacter() {
        java.io.File file = characterFile();
        if (!file.exists()) return true;
        try {
            java.io.File kept = new java.io.File(file.getPath() + ".unread-" + System.currentTimeMillis());
            java.nio.file.Files.move(file.toPath(), kept.toPath());
            System.out.println("[LLMNPC] her saved character could not be read; kept as " + kept.getName());
            return true;
        } catch (Throwable exc) {
            unreadKept = file.getPath();
            System.out.println("[LLMNPC] her saved character could not be read or moved; it is left as it is: " + exc);
            return false;
        }
    }

    /**
     * Replaces this freshly spawned body's character with the saved one. Returns false,
     * leaving the fresh one, if there is none or it cannot be read.
     */
    public boolean loadCharacter() {
        java.io.File file = characterFile();
        if (!file.exists()) {
            return false;
        }
        try {
            java.nio.ByteBuffer in = java.nio.ByteBuffer.wrap(java.nio.file.Files.readAllBytes(file.toPath()));
            int worldVersion = in.getInt();
            // Where she was spawned wins over where the file says she stood: the bridge chose a
            // loaded spot (her saved one, or beside the player when hers is not loaded). The file's
            // spot was the world's starting town, 2,500 tiles off and unloaded, and she stood
            // frozen there (2026-11-08).
            float spawnX = getX(), spawnY = getY(), spawnZ = getZ();
            load(in, worldVersion);              // called before any starting gear is added
            setUsername(username);
            setX(spawnX);
            setY(spawnY);
            setZ(spawnZ);
            setLastX(spawnX);
            setLastY(spawnY);
            setLastZ(spawnZ);
            IsoGridSquare square = getCell().getGridSquare((int) spawnX, (int) spawnY, (int) spawnZ);
            if (square != null) {
                setCurrent(square);
                unstick();
            }
            InventoryItem primary = savedHandItem(PRIMARY_KEY);
            InventoryItem secondary = savedHandItem(SECONDARY_KEY);
            System.out.println("[LLMNPC] loaded hands: " + getModData().rawget(PRIMARY_KEY) + " -> "
                + (primary == null ? "none" : primary.getFullType()));
            if (primary != null || secondary != null) {
                setPrimaryHandItem(primary);
                setSecondaryHandItem(secondary);
            }
            resetEquippedHandsModels();
            resetModelNextFrame();
            ride.reseatAfterLoad();          // saved in a vehicle: back in her seat once it loads
            return true;
        } catch (Throwable exc) {
            System.out.println("[LLMNPC] loading her character failed: " + exc);
            return false;
        }
    }

    /** Walk to a spot through the engine's own pathfinding. */
    /** How far on foot a lookout may be from where she stands, and how much ground around the watched spot counts. */
    private static final int LOOKOUT_REACH_TILES = 14;
    private static final int LOOKOUT_AROUND_TILES = 3;
    /** How much one step of walking costs a lookout, in squares seen. */
    private static final double LOOKOUT_STEP_COST = 0.2;
    /** Where she turns once she stands at her lookout; NaN when her walk is not to one. */
    private float viewX = Float.NaN;
    private float viewY = Float.NaN;

    /**
     * A lookout or sniper point (2026-12-16, roof ambush: told onto a roof she stood by a vent in its middle
     * and saw nothing of the lot). Of the squares she can walk to on her own floor, the one that sees the most of
     * the ground around that spot, by the engine's own line of sight: the one her eyes and her shots go by. She
     * walks there and turns to the spot. Result "no_view" when no square within reach sees any of it.
     */
    public void overlook(double x, double y, double z) {
        IsoGridSquare mine = getCurrentSquare();
        IsoGridSquare best = mine == null ? null
            : lookoutFor((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z), mine, LOOKOUT_AROUND_TILES,
                LOOKOUT_REACH_TILES);
        if (best == null) {
            cancelOrders();
            walkOrder = false;
            followTarget = null;
            stopPath("no_view");
            System.out.println("[LLMNPC] lookout: no square within reach sees " + (int) x + "," + (int) y + "," + (int) z);
            return;
        }
        System.out.println("[LLMNPC] lookout: " + best.getX() + "," + best.getY() + "," + best.getZ() + " for "
            + (int) x + "," + (int) y + "," + (int) z);
        if (best == mine) {
            cancelOrders();
            walkOrder = false;
            followTarget = null;
            stopPath("arrived");
            setPost();
        } else {
            walkTo(best.getX() + 0.5, best.getY() + 0.5, best.getZ());
        }
        viewX = (float) x;
        viewY = (float) y;
        if (best == mine) {
            faceView();
        }
    }

    /** At her lookout: turned to what she watches. */
    private void faceView() {
        if (Float.isNaN(viewX)) {
            return;
        }
        float dx = viewX - getX();
        float dy = viewY - getY();
        if (dx * dx + dy * dy > 0.01f) {
            setForwardDirection(dx, dy);
            facingAsked = getDirectionAngle();
        }
        viewX = Float.NaN;
        viewY = Float.NaN;
    }

    /**
     * The best square for a lookout within this many steps on foot, null when none sees any of the ground within
     * "around" tiles of the spot.
     */
    private IsoGridSquare lookoutFor(int tx, int ty, int tz, IsoGridSquare mine, int around, int reach) {
        java.util.ArrayList<IsoGridSquare> ground = new java.util.ArrayList<>();
        for (int dx = -around; dx <= around; dx++) {
            for (int dy = -around; dy <= around; dy++) {
                IsoGridSquare sq = getCell().getGridSquare(tx + dx, ty + dy, tz);
                if (sq != null && sq.isFree(false) && sq.TreatAsSolidFloor()) {
                    ground.add(sq);
                }
            }
        }
        if (ground.isEmpty()) {
            return null;
        }
        java.util.ArrayDeque<IsoGridSquare> queue = new java.util.ArrayDeque<>();
        java.util.HashMap<IsoGridSquare, Integer> steps = new java.util.HashMap<>();
        queue.add(mine);
        steps.put(mine, 0);
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        IsoGridSquare best = null;
        double bestScore = 0;
        // As far as her eyes go (updateLOS) and no further: in the dark or in fog a clear line is not yet a view.
        float sight = GameTime.getInstance().getViewDist();
        while (!queue.isEmpty()) {
            IsoGridSquare at = queue.poll();
            int walked = steps.get(at);
            int seen = 0;
            for (IsoGridSquare sq : ground) {
                float dz = (at.getZ() - sq.getZ()) * 3.0f;
                float far = (float) Math.sqrt(Math.pow(at.getX() - sq.getX(), 2) + Math.pow(at.getY() - sq.getY(), 2) + dz * dz);
                if (far <= sight && (at == sq || LosUtil.lineClear(getCell(), at.getX(), at.getY(), at.getZ(),
                        sq.getX(), sq.getY(), sq.getZ(), false) != LosUtil.TestResults.Blocked)) {
                    seen++;
                }
            }
            double score = seen - LOOKOUT_STEP_COST * walked;
            if (seen > 0 && (best == null || score > bestScore)) {
                best = at;
                bestScore = score;
            }
            if (walked >= reach) {
                continue;
            }
            for (int[] d : sides) {
                IsoGridSquare next = getCell().getGridSquare(at.getX() + d[0], at.getY() + d[1], at.getZ());
                if (next == null || steps.containsKey(next) || !next.isFree(false) || !next.TreatAsSolidFloor()
                        || blockedOnFoot(at, next)) {
                    continue;
                }
                steps.put(next, walked + 1);
                queue.add(next);
            }
        }
        return best;
    }

    /**
     * The nearest square on foot, within reach, with a line on that one square, not one of those to skip; null when
     * there is none. For a step aside to see one zombie (at a ladder's foot): the lookout that sees the most ground
     * may lie on another part of the roof, where no path goes (2026-12-17).
     */
    private IsoGridSquare lineSpotFor(IsoGridSquare target, IsoGridSquare mine, int reach, java.util.Set<IsoGridSquare> skip) {
        java.util.ArrayDeque<IsoGridSquare> queue = new java.util.ArrayDeque<>();
        java.util.HashMap<IsoGridSquare, Integer> steps = new java.util.HashMap<>();
        queue.add(mine);
        steps.put(mine, 0);
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        while (!queue.isEmpty()) {
            IsoGridSquare at = queue.poll();
            int walked = steps.get(at);
            if (at != mine && !skip.contains(at) && LosUtil.lineClear(getCell(), at.getX(), at.getY(), at.getZ(),
                    target.getX(), target.getY(), target.getZ(), false) != LosUtil.TestResults.Blocked) {
                return at;
            }
            if (walked >= reach) {
                continue;
            }
            for (int[] d : sides) {
                IsoGridSquare next = getCell().getGridSquare(at.getX() + d[0], at.getY() + d[1], at.getZ());
                if (next == null || steps.containsKey(next) || !next.isFree(false) || !next.TreatAsSolidFloor()
                        || blockedOnFoot(at, next)) {
                    continue;
                }
                steps.put(next, walked + 1);
                queue.add(next);
            }
        }
        return null;
    }

    /**
     * A wall or furniture between two squares side by side; a shut door she can open is no wall (2026-12-17: upstairs,
     * the room with the window onto them lay behind a shut door, and her lookout was a window that saw none of them).
     */
    private static boolean blockedOnFoot(IsoGridSquare from, IsoGridSquare to) {
        if (!from.isBlockedTo(to)) {
            return false;
        }
        IsoObject door = from.getDoorTo(to);
        if (door instanceof zombie.iso.objects.IsoDoor d) {
            return d.isLocked() || d.isLockedByKey() || d.isBarricaded();
        }
        if (door instanceof zombie.iso.objects.IsoThumpable t && t.isDoor()) {
            return t.isLocked() || t.isLockedByKey() || t.isBarricaded();
        }
        return true;
    }

    /**
     * Sent to a window ("shoot them from the window", 2026-12-17): a window belongs to one square, the far side of
     * the wall for half of them, and walking to that square ended "blocked" at a shut one and out on a porch roof
     * through an open one. She stands at it on her own side: the side in the building she is in, or else the
     * nearer one, and turns to it.
     */
    public void walkToWindow(double x, double y, double z) {
        IsoGridSquare square = getCell().getGridSquare((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        IsoWindow window = null;
        if (square != null) {
            var objects = square.getObjects();
            for (int i = 0; i < objects.size() && window == null; i++) {
                if (objects.get(i) instanceof IsoWindow found) window = found;
            }
        }
        // a window is on its square's north or west edge: the square across that edge
        IsoGridSquare other = window == null ? null : window.isNorth()
            ? getCell().getGridSquare(square.getX(), square.getY() - 1, square.getZ())
            : getCell().getGridSquare(square.getX() - 1, square.getY(), square.getZ());
        IsoGridSquare mine = getCurrentSquare();
        if (window == null || other == null || mine == null) {
            walkTo(x, y, z);
            return;
        }
        boolean inSquare = mine.getBuilding() != null && mine.getBuilding() == square.getBuilding();
        boolean inOther = mine.getBuilding() != null && mine.getBuilding() == other.getBuilding();
        IsoGridSquare side = inSquare != inOther ? (inSquare ? square : other)
            : Math.hypot(other.getX() + 0.5 - getX(), other.getY() + 0.5 - getY())
                < Math.hypot(square.getX() + 0.5 - getX(), square.getY() + 0.5 - getY()) ? other : square;
        System.out.println("[LLMNPC] window: to the one at " + square.getX() + "," + square.getY() + ", standing at "
            + side.getX() + "," + side.getY());
        walkTo(side.getX() + 0.5, side.getY() + 0.5, side.getZ());
        // turned to the window once there (faceView): the middle of the wall's edge it is in
        viewX = window.isNorth() ? square.getX() + 0.5f : square.getX();
        viewY = window.isNorth() ? square.getY() : square.getY() + 0.5f;
    }

    public void walkTo(double x, double y, double z) {
        cancelOrders();
        viewX = Float.NaN;
        viewY = Float.NaN;
        postSet = false;
        patrolWalking = false;
        followTarget = null;
        walkOrder = true;
        goalX = (float) x;
        goalY = (float) y;
        goalZ = (float) z;
        freeGoal();
        failures = 0;
        retryIn = 0;
        wayRetry = 0;
        wayWaited = 0;
        strolling = false;
        idleSeconds = 0;
        idleAnchorX = Float.NaN;
        windowing = false;
        windowsTried.clear();
        ladder = null;
        ladderEndsWalk = false;
        laddersTried.clear();
        // Sent to a ladder on her floor: she climbs it to the square at its top (2026-11-26, "climb up the ladder").
        IsoGridSquare goal = getCell().getGridSquare((int) Math.floor(x), (int) Math.floor(y), (int) Math.floor(z));
        IsoGridSquare top = goal != null && (int) Math.floor(z) == (int) Math.floor(getZ()) ? ladderTop(goal) : null;
        if (top != null) {
            goalX = top.getX() + 0.5f;
            goalY = top.getY() + 0.5f;
            goalZ = top.getZ();
            if (startLadderTo(goalX, goalY, goalZ, true)) return;
        }
        requestWalk();
    }

    static final int STAIRS_SEARCH_TILES = 25;

    /**
     * "floor up|down": to the floor above or below by the nearest stairs, then hold there (2026-11-27: "go upstairs
     * and check the bedrooms" in a two-storey house, she could only say she could not see the stairs). The goal is
     * a free square on that floor beside the stairs' far end; the game's pathfinder takes the stairs. "no_stairs" when
     * none are near.
     */
    public void walkFloor(String dir) {
        IsoGridSquare mine = getCurrentSquare();
        int z = (int) Math.floor(getZ());
        int dz = "down".equals(dir) ? -1 : 1;
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        if (mine == null || z + dz < 0) {
            stopPath("no_stairs");
            return;
        }
        int stairsZ = dz > 0 ? z : z - 1;    // stairs stand on the lower of the two floors
        IsoGridSquare best = null;
        boolean bestIndoors = false;
        float bestScore = Float.MAX_VALUE;
        for (int dx = -STAIRS_SEARCH_TILES; dx <= STAIRS_SEARCH_TILES; dx++) {
            for (int dy = -STAIRS_SEARCH_TILES; dy <= STAIRS_SEARCH_TILES; dy++) {
                IsoGridSquare st = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, stairsZ);
                if (st == null || !st.HasStairs()) continue;
                // The landing at the far end of the stairs: the square past the top piece one floor up, or past the
                // bottom piece on the floor below. A square merely near the stairwell was no start for a path back
                // down (2026-11-27: every follow from it failed until she was nudged off it).
                int sx = 0, sy = 0;
                if (st.HasStairsNorth()) sy = -1;
                else if (st.HasStairsWest()) sx = -1;
                else continue;
                int ex = dz > 0 ? sx : -sx, ey = dz > 0 ? sy : -sy;      // up: past the top; down: past the bottom
                IsoGridSquare next = getCell().getGridSquare(st.getX() + ex, st.getY() + ey, stairsZ);
                if (next != null && next.HasStairs()) continue;          // not the end piece
                IsoGridSquare t = getCell().getGridSquare(st.getX() + ex, st.getY() + ey, z + dz);
                if (t == null || t.HasStairs() || !t.isFree(false)) continue;
                float score = (float) Math.hypot(dx, dy);
                if (score < bestScore) {
                    bestScore = score;
                    best = t;
                    bestIndoors = st.getRoom() != null;
                }
            }
        }
        // Outdoors, a ladder on the outside of a building comes before stairs inside it: for those she would have to
        // go in through its doors (2026-12-23: told to get up on a roof and hold fire until he opened a door, she
        // went in through that very door for the stairs and let out what was behind it).
        if (best != null && bestIndoors && mine.getRoom() == null) {
            walkOrder = true;
            goalX = getX();
            goalY = getY();
            goalZ = z + dz;
            failures = 0;
            ladder = null;
            laddersTried.clear();
            if (startLadderTo(getX(), getY(), z + dz, true)) {
                ladderEndsWalk = true;
                return;
            }
            walkOrder = false;
        }
        if (best == null) {
            // No stairs: a ladder that leaves her floor that way (2026-12-16: called down from a roof she had
            // climbed to, she found no stairs and said she was stuck up there).
            walkOrder = true;
            goalX = getX();
            goalY = getY();
            goalZ = z + dz;
            failures = 0;
            ladder = null;
            laddersTried.clear();
            if (startLadderTo(getX(), getY(), z + dz, true)) {
                ladderEndsWalk = true;
                return;
            }
            walkOrder = false;
            System.out.println("[LLMNPC] floor " + dir + ": no stairs or ladder near");
            stopPath("no_stairs");
            return;
        }
        System.out.println("[LLMNPC] floor " + dir + ": to " + best.getX() + "," + best.getY() + "," + best.getZ());
        walkTo(best.getX() + 0.5, best.getY() + 0.5, best.getZ());
    }

    /**
     * The square a ladder on this square leads up to (the side its LADDER_ property names, above its highest
     * piece), or null. A ladder up two floors is one piece on each floor and one climb: taken as one floor up,
     * her goal was a room behind the wall halfway, and she went up to the roof and down again without end
     * (2026-12-16, the brick building's roof ladder in West Point).
     */
    static IsoGridSquare ladderTop(IsoGridSquare square) {
        IsoObject found = square.getLadder();
        if (found == null || found.getProperties() == null) return null;
        var props = found.getProperties();
        int dx = 0, dy = 0;
        if (props.has(zombie.core.properties.IsoPropertyType.LADDER_N)) dy = -1;
        else if (props.has(zombie.core.properties.IsoPropertyType.LADDER_S)) dy = 1;
        else if (props.has(zombie.core.properties.IsoPropertyType.LADDER_E)) dx = 1;
        else if (props.has(zombie.core.properties.IsoPropertyType.LADDER_W)) dx = -1;
        var cell = IsoWorld.instance.getCell();
        int z = square.getZ();
        for (int floors = 0; floors < 8; floors++) {
            IsoGridSquare above = cell.getGridSquare(square.getX(), square.getY(), z + 1);
            if (above == null || above.getLadder() == null) break;
            z++;
        }
        IsoGridSquare top = cell.getGridSquare(square.getX() + dx, square.getY() + dy, z + 1);
        return top != null && top.isSolidFloor() ? top : null;
    }

    /**
     * A goal on a square nobody can stand on (a table, a wall) has no path, ever: aim for the nearest free
     * square within 3 tiles instead, in the same room when there is one. 2026-11-16: move_to(HOME) went to
     * the home area's centre, which is under the living-room table, and she reported "blocked" for minutes.
     */
    private void freeGoal() {
        IsoGridSquare goal = getCell().getGridSquare((int) Math.floor(goalX), (int) Math.floor(goalY), (int) goalZ);
        if (goal == null || goal.isFree(false)) return;
        IsoGridSquare best = null;
        float bestScore = Float.MAX_VALUE;
        for (int dx = -3; dx <= 3; dx++) {
            for (int dy = -3; dy <= 3; dy++) {
                IsoGridSquare sq = getCell().getGridSquare(goal.getX() + dx, goal.getY() + dy, goal.getZ());
                if (sq == null || !sq.isFree(false)) continue;
                float score = (float) Math.hypot(dx, dy) + (sq.getRoom() == goal.getRoom() ? 0 : 5);
                if (score < bestScore) {
                    bestScore = score;
                    best = sq;
                }
            }
        }
        if (best != null) {
            goalX = best.getX() + 0.5f;
            goalY = best.getY() + 0.5f;
        }
    }

    private void requestWalk() {
        startPath();
        getPathFindBehavior2().pathToLocationF(goalX, goalY, goalZ);
    }

    public void followCharacter(IsoGameCharacter target) {
        // Building his list, a "follow" from her brain does not stop it: she follows again when the list is done
        // (2026-11-17: her brain's first plan after loading was follow, and it broke off the crate he had just
        // marked). Any other order, or his "stop building" option, still stops it.
        if ((jobs.job == NpcJobs.Job.BUILD || jobs.job == NpcJobs.Job.FETCH) && target instanceof IsoPlayer) {
            followTarget = target;
            postSet = false;
            return;
        }
        cancelOrders();
        postSet = false;
        followTarget = target;
        walkOrder = false;
        walking = false;
        failures = 0;
        retryIn = 0;
        lastResult = "following";
        windowing = false;
        windowFollow = false;
        windowFollowGaveUp = null;
        windowsTried.clear();
    }

    /** Attack the zombies she can see until none are left. */
    public void fight() {
        seekSeconds = 0;
        foughtFromPost = postSet;
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        foughtAny = false;
        retryIn = 0;
        failures = 0;
        windowsLeftShut.clear();
        windowsWalkedTo.clear();
        windowWalk = false;
        stopPath("fighting");
        wantedTarget = null;
        fighting = true;
        for (IsoZombie zombie : sharedSeen) {
            if (!spottedList.contains(zombie)) spottedList.add(zombie);   // at once, not next frame
        }
    }

    /**
     * Attack one zombie he marked ("go get that one", 2026-12-22: she went for the horde, not the one he pointed
     * at): the one nearest that spot. Until it is down she fights only it and whatever comes right on her, and the
     * fight ends with it. None there: an ordinary fight.
     */
    public void fightThat(float x, float y, float z) {
        fight();
        IsoZombie best = null;
        float bestGap = WANTED_SPOT_TILES;
        for (IsoZombie zombie : getCell().getZombieList()) {
            if (zombie.isDead() || OtherNpcs.is(zombie) || Math.abs(zombie.getZ() - z) > 0.5f) continue;
            float gap = (float) Math.hypot(zombie.getX() - x, zombie.getY() - y);
            if (gap <= bestGap) {
                best = zombie;
                bestGap = gap;
            }
        }
        wantedTarget = best;
        if (best != null && !spottedList.contains(best)) spottedList.add(best);
        System.out.println("[LLMNPC] fight: " + (best != null
            ? String.format(java.util.Locale.ROOT, "the one he marked, %.1f tiles from her", DistTo(best)) : "no zombie at the marked spot"));
    }

    private static final float WANTED_SPOT_TILES = 3.0f;
    private IsoZombie wantedTarget;   // the one zombie this fight is for

    /** Run from the zombies she can see until they are well behind her. */
    public void fleeZombies() {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        startFlee(true);
    }

    /** Bandage a person's wounds, worst first, until none are left or she runs out. */
    public void treat(IsoGameCharacter who) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        patient = who;
        treatSeconds = BANDAGE_SECONDS;
        bandagedNow = 0;
        treating = true;
        stopPath("treating");
    }

    /** Smokes this cigarette now (her character pack); false when she is busy with care already. */
    public boolean smoke(InventoryItem item) {
        return care.smoke(item);
    }

    /** Eat the named food, or the best she has ("" = her choice). Result: ate, no_food, not_hungry, no_such_item. */
    public void eat(String words) {
        startCareOrder();
        care.orderEat(words == null ? "" : words);
    }

    /** Drink the named drink, else what she carries, else a tap nearby. Result: drank, no_drink, not_thirsty. */
    public void drink(String words) {
        startCareOrder();
        care.orderDrink(words == null ? "" : words);
    }

    /** Wash at the nearest tap or sink. Result: washing, then washed; or not_dirty, no_water, tap_unreachable. */
    public void wash() {
        startCareOrder();
        care.orderWash();
    }

    /** 0 clean to 1 filthy (blood and dirt over her body), for the brain. */
    public float dirtiness() {
        return care.dirtiness();
    }

    /** Hand the thing she carries that the words name to the player. Result: giving, then given; or
     * no_such_item, give_refused (clothes she wears, outside love mode), give_unreachable. */
    public void give(String words, boolean love, boolean may, boolean mayJournal) {
        give(words, love, may, mayJournal, 1);
    }

    /** words: one kind, or several split by commas; each: how many of each kind (2026-11-28). */
    public void give(String words, boolean love, boolean may, boolean mayJournal, int each) {
        startCareOrder();
        care.orderGive(words == null ? "" : words, love, may, mayJournal, each);
    }

    /** Take the thing the player carries that the words name (his item id when he right-clicked it, else -1) into
     * her things, to carry for him. Result: taking, then taken; or take_no_item, take_worn, take_no_room, take_too_heavy,
     * take_unreachable. */
    public void take(String words, int id) {
        take(words, id, 1);
    }

    public void take(String words, int id, int each) {
        startCareOrder();
        care.orderTake(words == null ? "" : words, id, each);
    }

    /** Sleep here until rested or woken. Result: sleeping, then slept or woke; or not_tired, not_safe. */
    public void sleep() {
        if (care.restingInBed()) {
            return;                 // already on her way to bed or in it: a second "sleep" must not stand her up
        }
        if (down.capped()) {
            restInBed(false);       // weak after being down: a rest in a bed, not a nap on the floor
            return;
        }
        startCareOrder();
        care.orderSleep();
    }

    /** His bed while he sleeps in it (null: he is up), and whether she shares it (NpcCare.setHisBed). */
    public void setHisBed(IsoObject bed, boolean share) {
        care.setHisBed(bed, share);
    }

    /** He fell asleep near her: she sleeps now too, put where she sleeps (NpcCare.sleepWithHim). */
    public boolean sleepWithHim(IsoGameCharacter player) {
        if (isDead() || !"up".equals(down.phaseName()) || player == null) return false;
        return care.sleepWithHim(player);
    }

    /** After a night with him, once: "why|words" for her brain ("" if none). */
    public String takeMorning() {
        return care.takeMorning();
    }

    public String bedDebugForTests() {
        return care.bedDebug() + " busy=" + care.busy();
    }

    /** She is going to, or lying in, his bed with him: the bridge lies her on the other half. */
    public boolean sharingHisBed() {
        return care.sharingHisBed();
    }

    /** Woken by the player speaking to her ("player") or by the brain. */
    public void wakeFor(String why) {
        care.wakeFor(why == null || why.isEmpty() ? "player" : why);
    }

    /** What she holds to fight with, for the switch in her menu: "gun" or "melee" (bare hands too). */
    // Our characters in the world now, in a steady order (the lighting hook gives each a slot of its own).
    private static final java.util.List<NpcBody> PRESENT = new java.util.concurrent.CopyOnWriteArrayList<>();

    static java.util.List<NpcBody> present() {
        return PRESENT;
    }

    /** In the world, alive, and carrying a light that is on: the lighting hook draws it. */
    boolean showsLight() {
        return !isDead() && getCurrentSquare() != null && getVehicle() == null && care.lightOn();
    }

    /** Dark where she stands: the daylight is low, and she is not in a room with a light on. Steady between two levels. */
    private boolean wasDark;

    boolean careDark() {
        IsoGridSquare square = getCurrentSquare();
        if (square == null) return false;
        float day = zombie.iso.weather.ClimateManager.getInstance().getDayLightStrength();
        boolean dark = wasDark ? day < 0.35f : day < 0.25f;
        if (dark && square.getRoom() != null) {
            for (zombie.iso.objects.IsoLightSwitch light : square.getRoom().lightSwitches) {
                if (light.isActivated() && light.canSwitchLight()) {
                    dark = false;
                    break;
                }
            }
        }
        wasDark = dark;
        return dark;
    }

    /** His word on her flashlight: on or off; "" when done, else why not. It stands until the light around her changes. */
    public String flashlight(boolean on) {
        return care.orderLight(on);
    }

    /** Nothing asked of her and nothing on: standing or sitting by, no walk, fight, job, meal or wound to see to. */
    public boolean atEase() {
        return !walking && !inFight() && !fleeing && !treating && !treatAnimating && !looting && !forcing && !windowing
            && !reloading && !racking && !care.busy() && !care.asleep() && !jobs.busy() && !down.active() && !down.rising()
            && getVehicle() == null && !isAsleep() && nearestZombie(NpcCare.READY_TILES) == null;
    }

    /** What her reserve lacks by those levels: "dressing=2,food=1", "" when it is full. */
    public String reserveShort(String levels) {
        StringBuilder out = new StringBuilder();
        care.reserveShort(levels).forEach((kind, n) -> out.append(out.length() > 0 ? "," : "").append(kind).append('=').append(n));
        return out.toString();
    }

    /** Takes from that container what her reserve lacks; the names taken, "/" between, "" for nothing. */
    public String reserveTopUp(zombie.inventory.ItemContainer box, String levels) {
        return String.join("/", care.reserveTopUp(box, levels));
    }

    public boolean smokingNow() {
        return care.smoking();
    }

    public String weaponKind() {
        HandWeapon away = care.rested();
        if (away != null && !(getPrimaryHandItem() instanceof HandWeapon)) return away.isRanged() ? "gun" : "melee";
        return gunInHands() != null ? "gun" : "melee";
    }

    public boolean carriesGun() {
        return care.carriesGun();
    }

    /**
     * The switch in her menu (2026-12-17): her gun, or her best melee weapon, in hand now, and whatever she
     * was doing goes on. It names what she holds and no more: a gun run dry still sends her back to melee, and an
     * order to equip the other moves the switch. Returns what she holds after; "none" when she carries no such
     * weapon, "busy" in the middle of a reload.
     */
    public String holdWeaponKind(String kind) {
        if (reloading || racking) return "busy";
        return care.holdKind("gun".equals(kind));
    }

    /** Hold a weapon: by name, "best" melee or "gun". Keeps whatever else she was doing. */
    public void equip(String words, boolean mayWear) {
        care.orderEquip(words == null ? "" : words, mayWear);
    }

    /** The last thing she did for herself: "ate=Chips", "drank=tap", "slept=6.0h", "woke=zombie", "equipped=Axe". */
    public String careReport() {
        return care.report();
    }

    // The player's blows pass her by (2026-11-12): no friendly fire, melee or shot.
    static boolean fromPlayer(zombie.characters.IsoGameCharacter wielder) {
        return wielder instanceof IsoPlayer && !(wielder instanceof NpcBody);
    }

    @Override
    public float Hit(zombie.inventory.types.HandWeapon weapon, zombie.characters.IsoGameCharacter wielder,
                     float damageSplit, boolean ignoreDamage, float modDelta, boolean remote) {
        if (fromPlayer(wielder)) return 0f;
        return super.Hit(weapon, wielder, damageSplit, ignoreDamage, modDelta, remote);
    }

    @Override
    public float processHitDamage(zombie.inventory.types.HandWeapon weapon, zombie.characters.IsoGameCharacter wielder,
                                  float damageSplit, boolean ignoreDamage, float modDelta) {
        if (fromPlayer(wielder)) return 0f;
        return super.processHitDamage(weapon, wielder, damageSplit, ignoreDamage, modDelta);
    }

    public boolean sleepingNow() {
        return care.asleep();
    }

    /** "hurt", "uneasy" or "", for her portrait (NpcCare.feeling). */
    public String feeling() {
        return care.feeling();
    }

    private void startCareOrder() {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        failures = 0;
        stopPath("none");
    }

    // For NpcCare.
    boolean careCanStart() {
        return !fleeing && !inFight() && !treating && !looting && !reloading && !racking
            && orderHoldSeconds <= 0 && feelsSafe() && nearestZombie(AWARE_TILES) == null && !(walkOrder && walking);
    }
    IsoGameCharacter careFollowTarget() { return followTarget; }
    boolean careHasWalkOrder() { return walkOrder; }
    float careCalmSeconds() { return calmSeconds; }
    float careFrameSeconds() { return frameSeconds(); }

    /** Reason to have a weapon in hand: a fight, a flight, an aim, or a zombie she sees within that many tiles. */
    boolean careDanger(float tiles) {
        if (inFight() || fleeing || vars.aiming || ladderHeld || nearestZombie(tiles) != null) return true;
        // The dead she sees on another floor count too (2026-12-22: on the roof with two at the ladder's foot her
        // rifle stayed on her back, so she neither shot them nor stepped along the edge for a line on them).
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && DistTo(zombie) <= tiles) return true;
        }
        return false;
    }

    /** Her hands are in use, or about to be: no moment to put a weapon away. */
    boolean careHandsBusy() {
        return jobs.busy() || treating || treatAnimating || looting || forcing || reloading || racking || windowing
            || down.active() || down.rising();
    }
    boolean careWalking() { return walking; }
    boolean pathing() { return walking; }
    java.util.List<InventoryItem> careItems() { return allItems(); }
    void careStopPath(String result) { stopPath(result); }
    void careResult(String result) { stopPath(result); }
    void careRememberOrder() { resumeResult = lastResult; }
    void careResumeOrder() { resumeOrder(); }
    void careWalkTo(float x, float y, float z, String result) {
        startPath();
        lastResult = result;
        getPathFindBehavior2().pathToLocationF(x, y, z);
    }

    /** A walk of the player's build order: her brain's result stays as it was. */
    void careWalkKeep(float x, float y, float z) {
        String keep = lastResult;
        startPath();
        lastResult = keep;
        getPathFindBehavior2().pathToLocationF(x, y, z);
    }

    void careStopKeep() { stopPath(lastResult); }

    /**
     * Search a container (key "c...", from the scan) and take what the tags want, earlier tags
     * first, while she has room; or pick up the items lying on a square (key "i..."). Tags may be
     * kinds (food, drink, medical, ammo, weapon, tool, clothing, bag, books, light, everything) or
     * words in an item's name; none means DEFAULT_TAGS.
     */
    public void loot(String key, String tags) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        failures = 0;
        lootKey = key == null ? "" : key;
        List<String> wanted = new ArrayList<>();
        lootCountMost = LOOT_MOST_ITEMS;
        lootInside = false;
        lootHeavy = "";
        for (String tag : (tags == null ? "" : tags).split(",")) {
            if (tag.startsWith("inside:")) {
                lootInside = true;
            } else if (tag.startsWith("count:")) {
                try {
                    lootCountMost = Math.max(1, Math.min(LOOT_MOST_ITEMS, Integer.parseInt(tag.substring(6).trim())));
                } catch (NumberFormatException ignored) {
                    // the most, then
                }
            } else if (!tag.isBlank()) wanted.add(tag.replace('_', ' ').trim());
        }
        lootTags = wanted.isEmpty() ? NpcHands.DEFAULT_TAGS : wanted;
        lootSpot = null;
        lootSpotsTried.clear();
        lootTaken.clear();
        lootNoRoom = false;
        lootReport = "";
        sweeping = lootKey.startsWith("b");
        sweepBuilding = -1;
        if (sweeping) {
            try {
                sweepBuilding = Long.parseLong(lootKey.substring(1));
            } catch (NumberFormatException e) {
                sweeping = false;
            }
        }
        sweepBox = null;
        sweepVisited.clear();
        sweepLeft.clear();
        sweepSearched = 0;
        sweepUnreachable = 0;
        lootBody = null;
        lootVehicle = null;
        vehicleParts.clear();
        vehiclePart = -1;
        doorsOpened.clear();
        vehicleLeft.clear();
        vehicleLocked.clear();
        vehicleOpened = 0;
        looting = true;
        stopPath("looting");
    }

    // ---------------------------------------------------------------- hauling (LLMNPC_Work, 2026-11-25)

    /**
     * The containers a handle names, for hauling: a container or furniture ("c", "o", every part of a
     * two-tile one), a dead body ("k"), a vehicle's trunk, seats and glovebox ("v"), or every container
     * of a building on her floor ("b"). Empty when it names none here.
     */
    /** The building with this key ("b<id>"), from one of its loaded squares on her floor; null when none is loaded. */
    public zombie.iso.areas.IsoBuilding buildingByKey(String key) {
        IsoGridSquare mine = getCurrentSquare();
        if (key == null || !key.startsWith("b") || mine == null) return null;
        long id;
        try {
            id = Long.parseLong(key.substring(1));
        } catch (NumberFormatException e) {
            return null;
        }
        var defs = IsoWorld.instance.getMetaGrid().getBuildings();
        for (int d = 0; d < defs.size(); d++) {
            BuildingDef def = defs.get(d);
            if (def.getID() != id) continue;
            for (int x = def.getX(); x < def.getX2(); x++) {
                for (int y = def.getY(); y < def.getY2(); y++) {
                    IsoGridSquare square = getCell().getGridSquare(x, y, mine.getZ());
                    if (square != null && square.getBuildingDef() == def && square.getBuilding() != null) return square.getBuilding();
                }
            }
        }
        return null;
    }

    public ArrayList<zombie.inventory.ItemContainer> haulContainers(String key) {
        ArrayList<zombie.inventory.ItemContainer> out = new ArrayList<>();
        if (key == null || key.isEmpty() || getCell() == null) return out;
        if (key.startsWith("c") || key.startsWith("o")) {
            IsoObject box = NpcHands.findContainer(getCell(), key);
            if (box == null) return out;
            List<IsoObject> parts = box.getSquare() == null ? List.of() : Surroundings.partsOf(getCell(), box);
            for (IsoObject part : parts.isEmpty() ? List.of(box) : parts) {
                for (int c = 0; c < part.getContainerCount(); c++) {
                    if (part.getContainerByIndex(c) != null) out.add(part.getContainerByIndex(c));
                }
            }
        } else if (key.startsWith("k")) {
            String[] p = key.substring(1).split("_");
            try {
                IsoGridSquare square = getCell().getGridSquare(Integer.parseInt(p[0]), Integer.parseInt(p[1]), Integer.parseInt(p[2]));
                int nth = Integer.parseInt(p[3]), seen = 0;
                var still = square == null ? null : square.getStaticMovingObjects();
                for (int i = 0; still != null && i < still.size(); i++) {
                    if (still.get(i) instanceof zombie.iso.objects.IsoDeadBody body && !body.isAnimal() && ++seen == nth
                        && body.getContainer() != null) out.add(body.getContainer());
                }
            } catch (RuntimeException ignored) {
                // not a body key
            }
        } else if (key.startsWith("v")) {
            for (zombie.vehicles.BaseVehicle vehicle : getCell().getVehicles()) {
                if (!key.equals(Surroundings.vehicleKey(vehicle))) continue;
                for (int i = 0; i < vehicle.getPartCount(); i++) {
                    var part = vehicle.getPartByIndex(i);
                    if (part.getItemContainer() != null) out.add(part.getItemContainer());
                }
            }
        } else if (key.startsWith("b")) {
            IsoGridSquare mine = getCurrentSquare();
            long id;
            try {
                id = Long.parseLong(key.substring(1));
            } catch (NumberFormatException e) {
                return out;
            }
            var defs = IsoWorld.instance.getMetaGrid().getBuildings();
            for (int d = 0; mine != null && d < defs.size(); d++) {
                BuildingDef def = defs.get(d);
                if (def.getID() != id) continue;
                for (int x = def.getX(); x < def.getX2(); x++) {
                    for (int y = def.getY(); y < def.getY2(); y++) {
                        IsoGridSquare square = getCell().getGridSquare(x, y, mine.getZ());
                        if (square == null || square.getBuildingDef() != def) continue;
                        var objects = square.getObjects();
                        for (int i = 0; i < objects.size(); i++) {
                            for (int c = 0; c < objects.get(i).getContainerCount(); c++) {
                                var box = objects.get(i).getContainerByIndex(c);
                                if (box != null) out.add(box);
                            }
                        }
                    }
                }
            }
        }
        return out;
    }

    /** The items lying on the square an "i" handle names (every one of that kind there). */
    public ArrayList<IsoWorldInventoryObject> haulGround(String key) {
        return key == null || !key.startsWith("i") || getCell() == null ? new ArrayList<>()
            : new ArrayList<>(NpcHands.findGround(getCell(), key));
    }

    /** Whether an item is one of what he asked to haul: her search's tags ("food", "tools", "everything") or a
     * word from its name, any of several separated by commas. */
    public boolean haulWants(InventoryItem item, String what) {
        if (item == null) return false;
        if (what == null || what.isBlank()) return NpcHands.wants(item, "everything");
        for (String w : what.split(",")) {
            if (!w.isBlank() && NpcHands.wants(item, w.trim())) return true;
        }
        return false;
    }

    /** What the last loot took and left: "took=Canned Beans x2/Bandage,left=Spoon". */
    public String lootReport() {
        return lootReport;
    }

    /**
     * Puts her back in the world after the ground under her was unloaded. When the player goes far
     * enough, her chunk unloads and takes her out of the cell's update list; the engine puts real
     * players back every frame, but not her, so she stood frozen and no order moved her (a test
     * teleport of 9,000 tiles, 2026-11-06). Called by the bridge every tick: "in", "away" while her
     * square is not loaded, "back" when she was just put back.
     */
    public String keepInWorld() {
        zombie.iso.IsoCell cell = IsoWorld.instance.getCell();
        if (cell == null) {
            return "in";
        }
        boolean listed = cell.getObjectList().contains(this) || cell.getAddList().contains(this);
        if (listed && getCurrentSquare() != null) {
            return "in";
        }
        // Loaded far from the player (a save with her elsewhere), or placed before the ground there
        // loaded: listed but standing on no square, which freezes her just the same.
        IsoGridSquare square = cell.getGridSquare((int) Math.floor(getX()), (int) Math.floor(getY()), (int) Math.floor(getZ()));
        if (square == null) {
            return "away";
        }
        setCurrent(square);
        if (!listed) {
            cell.getAddList().add(this);
        }
        getPathFindBehavior2().cancel();
        setPath2(null);
        walking = false;
        System.out.println("[LLMNPC] back in the world at " + square.getX() + "," + square.getY() + "," + square.getZ());
        return "back";
    }

    private static final zombie.scripting.objects.MoodleType[] FELT = {
        zombie.scripting.objects.MoodleType.HUNGRY, zombie.scripting.objects.MoodleType.THIRST,
        zombie.scripting.objects.MoodleType.TIRED, zombie.scripting.objects.MoodleType.ENDURANCE,
        zombie.scripting.objects.MoodleType.PANIC, zombie.scripting.objects.MoodleType.PAIN,
        zombie.scripting.objects.MoodleType.SICK, zombie.scripting.objects.MoodleType.STRESS,
        zombie.scripting.objects.MoodleType.UNHAPPY, zombie.scripting.objects.MoodleType.BORED,
        zombie.scripting.objects.MoodleType.WET, zombie.scripting.objects.MoodleType.HAS_A_COLD,
        zombie.scripting.objects.MoodleType.HYPOTHERMIA, zombie.scripting.objects.MoodleType.HYPERTHERMIA,
        zombie.scripting.objects.MoodleType.DRUNK, zombie.scripting.objects.MoodleType.HEAVY_LOAD,
        zombie.scripting.objects.MoodleType.ZOMBIE};

    /**
     * How someone feels, from the game's moodles: "hungry:2,tired:1". The brain words them and
     * keeps to what shows on the player (missing-sense check: "are you hungry?" was a guess).
     */
    public String needsOf(IsoGameCharacter who) {
        if (who == null || who.getMoodles() == null) {
            return "";
        }
        StringBuilder out = new StringBuilder();
        for (var type : FELT) {
            int level = who.getMoodles().getMoodleLevel(type);
            if (level > 0) {
                if (out.length() > 0) out.append(',');
                String name = type.toString().toLowerCase();
                out.append(name.substring(name.lastIndexOf(':') + 1).replaceAll("[^a-z_]", "")).append(':').append(level);
            }
        }
        return out.toString();
    }

    /** What kind of place she stands in, from the map's zones: "Forest", "TownZone", "Farm". */
    public String areaOf() {
        IsoGridSquare square = getCurrentSquare();
        String zone = square == null ? null : square.getZoneType();
        return zone == null ? "" : zone.replaceAll("[|;,=]", " ");
    }

    /** Power and tap water as vanilla judges them: "power=on,generator=no,water=off". */
    public String utilities() {
        double days = GameTime.getInstance().getWorldAgeHours() / 24
            + (zombie.SandboxOptions.instance.getTimeSinceApo() - 1) * 30;
        int powerOff = zombie.SandboxOptions.instance.getElecShutModifier();
        int waterOff = zombie.SandboxOptions.instance.getWaterShutModifier();
        boolean grid = powerOff > -1 && days < powerOff;
        IsoGridSquare square = getCurrentSquare();
        boolean here = square != null && square.haveElectricity();
        // No power where she stands, and a generator near her that is not running: said with the power itself
        // (2026-12-23: asked to get the power back on, with one on the lawn, she spoke of the dead grid only).
        String spare = "";
        if (!grid && !here && square != null) {
            double best = Double.MAX_VALUE;
            for (int x = square.getX() - 20; x <= square.getX() + 20; x++) {
                for (int y = square.getY() - 20; y <= square.getY() + 20; y++) {
                    IsoGridSquare s = getCell().getGridSquare(x, y, 0);
                    if (s == null) continue;
                    for (int i = 0; i < s.getObjects().size(); i++) {
                        if (s.getObjects().get(i) instanceof zombie.iso.objects.IsoGenerator g && !g.isActivated()) {
                            double gap = Math.hypot(x - square.getX(), y - square.getY());
                            if (gap < best) {
                                best = gap;
                                spare = ",spare=fuel " + Math.round(g.getFuelPercentage()) + "% and "
                                    + (g.isConnected() ? "connected" : "not connected");
                            }
                        }
                    }
                }
            }
        }
        return "power=" + (grid || here ? "on" : "off") + ",generator=" + (here && !grid ? "yes" : "no")
            + ",water=" + (waterOff > -1 && days < waterOff ? "on" : "off") + spare;
    }

    /**
     * The world's sounds she is within earshot of, as "label:x:y;...": what the game makes zombies
     * hear, so a gunshot, an alarm or banging carries as far for her. Her own and the player's noise
     * is left out (she sees what he does). The brain tells each sound once.
     */
    public String heardSounds() {
        StringBuilder out = new StringBuilder();
        int listed = 0;
        for (var sound : zombie.WorldSoundManager.instance.soundList) {
            if (sound == null || listed >= 6) continue;
            Object source = sound.source;
            if (source == this || source instanceof IsoPlayer || sound.sourceIsPlayer) continue;
            if (Math.abs(sound.z - getZ()) > 1) continue;
            double gap = Math.hypot(sound.x - getX(), sound.y - getY());
            if (gap > sound.radius || gap < 1) continue;
            String label;
            if (sound.sourceIsZombie || source instanceof IsoZombie) {
                label = "banging, like zombies at a door or wall";
            } else if (sound.sourceIsVehicle() || source instanceof zombie.vehicles.BaseVehicle) {
                label = sound.radius >= 50 ? "a car alarm or horn" : "an engine";
            } else if (source instanceof zombie.iso.objects.IsoRadio || source instanceof zombie.iso.objects.IsoTelevision) {
                label = "music or voices from a radio or TV";
            } else if (sound.radius >= 100) {
                label = "a very loud noise, like an alarm or a gunshot";
            } else if (sound.radius >= 30) {
                label = "a loud noise";
            } else {
                label = "a noise";
            }
            out.append(label).append(':').append(sound.x).append(':').append(sound.y).append(';');
            listed++;
        }
        heardZombies(out);
        return out.toString();
    }

    // Zombies she cannot see but is close enough to hear (2026-11-17: one groaned behind the wall of her
    // room and she never knew). Their groans and steps are only sounds for the player's speakers, not world
    // sounds, so the list above never has them. Each is told where it was when first heard, again after a minute.
    static final float HEAR_ZOMBIE_TILES = 6f;
    static final long HEAR_ZOMBIE_AGAIN_MS = 60_000;
    private final java.util.Map<IsoZombie, long[]> zombiesHeard = new java.util.WeakHashMap<>();

    private void heardZombies(StringBuilder out) {
        if (getCell() == null || isAsleep()) return;
        long now = System.currentTimeMillis();
        int listed = 0;
        for (IsoZombie z : getCell().getZombieList()) {
            if (listed >= 3) break;
            if (z == null || z.isDead() || !sameFloor(z) || spottedList.contains(z) || OtherNpcs.is(z)) continue;
            float gap = DistTo(z);
            if (gap > HEAR_ZOMBIE_TILES) continue;
            long[] told = zombiesHeard.get(z);
            if (told == null || now - told[2] > HEAR_ZOMBIE_AGAIN_MS) {
                told = new long[] {(long) z.getX(), (long) z.getY(), now, Math.max(1, Math.round(gap))};
                zombiesHeard.put(z, told);
            }
            out.append("a zombie groaning about ").append(told[3]).append(told[3] == 1 ? " tile" : " tiles")
                .append(" away, out of sight:").append(told[0]).append(':').append(told[1]).append(';');
            listed++;
        }
    }

    /** What she carries loose in her bags. */
    public String carrying() {
        return NpcHands.carrying(this, 40);   // at 12 a manual hid in "and 1 more" (2026-11-08)
    }

    /** What she holds in her hands. */
    public String holding() {
        HandWeapon away = care.rested();
        if (away != null && getPrimaryHandItem() == null) {
            return "nothing (your " + away.getDisplayName() + " is put away while it is calm; it is back in your hands by itself the moment there is danger)";
        }
        return NpcHands.holding(this);
    }

    /** What anyone holds, for the bridge: the player's hands. */
    public String holdingOf(IsoGameCharacter who) {
        return who == null ? "" : NpcHands.holding(who);
    }

    /** What anyone wears that shows. */
    public String wearingOf(IsoGameCharacter who) {
        return who == null ? "" : NpcHands.wearing(who, 8);
    }

    private void cancelOrders() {
        if (forcing && isCurrentState(zombie.ai.states.ForceOpenState.instance())) {
            zombie.ai.states.ForceOpenState.instance().forceStopped(this);
        }
        forcing = false;
        endCharge(false);
        backedSeconds = 0;
        care.cancel();
        stopLootAnimation();
        looting = false;
        stopTreatAnimation();
        wantedTarget = null;
        fighting = false;
        defending = false;
        fleeing = false;
        treating = false;
        bandagingReflex = false;
        ride.cancelBoarding();
        jobs.cancel();
        getInOrder = false;
        getOutOrder = false;
        walkAfterRide = false;
    }

    public int bandagesLeft() {
        return bandagesCarried().size();
    }

    /** True while she is attacking, on orders or in her own defence. */
    public boolean inFight() {
        return fighting || defending || foeFight;
    }

    // ---------------------------------------------------------------- hostile people (2026-12-27)
    // Other mods put living people in the world, some of them out to kill him (reported with Last Ones Standing
    // 1993: she watched raiders beat him to death). The Lua side (LLMNPC_Hostiles) asks those mods who is hostile and
    // names the nearest one here. She goes for that one with what she holds: a loaded gun from its range, else up
    // close. The dead right on her still come first, and so does running for her life.

    private volatile IsoPlayer foe;
    private boolean foeFight;
    private float foeAimSeconds;
    private float foeRepathIn;
    private static final float FOE_TILES = 25.0f;
    private static final float FOE_AIM_SECONDS = 0.8f;
    private static final float FOE_RUN_TILES = 3.0f;
    private static final float FOE_POOR_CHANCE = 25.0f;      // the game's own chance for the shot, 0 to 100
    private static final float FOE_POOR_WAIT_SECONDS = 2.5f; // a poor shot is held this long at most
    private static final float FOE_CLOSE_TILES = 4.0f;       // this close she shoots whatever the chance

    /** The hostile person she should take on, or null for none. */
    public void setFoe(IsoPlayer person) {
        foe = person == this ? null : person;
    }

    /**
     * The living people within this many tiles of him or of her, other than the two of them: the Lua side sorts
     * friend from foe. (The cell's list of everything that moves cannot be read from Lua.)
     */
    public ArrayList<IsoPlayer> peopleNear(float tiles) {
        ArrayList<IsoPlayer> people = new ArrayList<>();
        IsoPlayer him = IsoPlayer.getInstance();
        for (IsoMovingObject thing : getCell().getObjectList()) {
            if (thing instanceof IsoPlayer person && person != this && person != him && !person.isDead()
                    && !(person instanceof zombie.characters.animals.IsoAnimal)
                    && (DistTo(person) <= tiles || (him != null && him.DistTo(person) <= tiles))) {
                people.add(person);
            }
        }
        return people;
    }

    /** True while she is fighting a hostile person. */
    public boolean fightingFoe() {
        return foeFight;
    }

    private boolean foeToFight() {
        IsoPlayer person = foe;
        if (person == null || person.isDead() || person.getCurrentSquare() == null || person.getVehicle() != null
                || shutIn || holdBack || fleeing || treating || ride.seated() || !sameFloor(person)
                || DistTo(person) > FOE_TILES) {
            return false;
        }
        return nearestZombie(DEFEND_TRIGGER_TILES) == null;
    }

    private void endFoe() {
        foeFight = false;
        foeAimSeconds = 0;
        vars.aiming = aimRaised = false;
        System.out.println("[LLMNPC] foe: over");
        resumeOrder();
    }

    private void steerFoe() {
        IsoPlayer person = foe;
        float gap = DistTo(person);
        if (!foeFight) {
            foeFight = true;
            foeAimSeconds = 0;
            foeRepathIn = 0;
            resumeResult = lastResult;
            System.out.println(String.format(java.util.Locale.ROOT, "[LLMNPC] foe: a hostile person %.1f tiles off, gun=%s",
                gap, loadedGun() != null));
        }
        lookTarget = person;
        float dx = person.getX() - getX();
        float dy = person.getY() - getY();
        boolean busy = isAttackStarted() || isPerformingAttackAnimation() || isCurrentState(SwipeStatePlayer.instance())
            || isCurrentState(PlayerHitReactionState.instance());
        boolean shot = loadedGun() != null && gap > GUN_SHOVE_REACH_TILES && gap <= shootRange() && CanSee(person);
        if (shot || gap <= reach()) {
            if (walking) {
                stopPath("fighting");
            }
            if (isSitOnGround()) {
                setSitOnGround(false);
            }
            vars.aiming = aimRaised = shot;
            if (dx != 0.0f || dy != 0.0f) {
                setForwardDirection(dx, dy);
                facingAsked = getDirectionAngle();
            }
            if (busy) {
                foeAimSeconds = 0;
                return;
            }
            if (shot && (foeAimSeconds += frameSeconds()) < FOE_AIM_SECONDS) {
                return;
            }
            // Measured 2026-12-27: firing as soon as the aim was up she spent twelve rounds at chances of 5 to 40.
            float chance = shot ? hitChance(person) : -1.0f;
            if (shot && chance >= 0 && chance < FOE_POOR_CHANCE && gap > FOE_CLOSE_TILES
                    && foeAimSeconds < FOE_POOR_WAIT_SECONDS) {
                return;
            }
            foeAimSeconds = 0;
            setDoShove(!shot && gunInHands() != null);
            AttemptAttack(0.0f);
            vars.initiateAttack = isInitiateAttack();
            return;
        }
        vars.aiming = aimRaised = false;
        if (!walking || (foeRepathIn -= frameSeconds()) <= 0) {
            foeRepathIn = FIGHT_REPATH_SECONDS;
            startPath();
            lastResult = "fighting";
            getPathFindBehavior2().pathToLocationF(person.getX(), person.getY(), person.getZ());
        }
        vars.running = gap > FOE_RUN_TILES;
    }

    // ---------------------------------------------------------------- the start (2026-11-28)

    private volatile boolean unseen = false;

    /**
     * Zombies pass her by (they skip a ghost when they pick a target): trapped in her house while the herd is
     * about, and waiting about after he turned her down ("she won't be targeted"). Only the ghost check:
     * "invisible" would hide her speech too.
     */
    public void setUnseen(boolean on) {
        unseen = on;
    }

    public boolean isUnseen() {
        return unseen;
    }

    private volatile boolean shutIn = false;

    /** Shut in her house at the start, waiting for him (2026-11-28): she starts no fight; one going on ends. */
    public void setShutIn(boolean on) {
        shutIn = on;
        if (on && inFight()) endFight("held");
    }

    @Override
    public boolean isGhostMode() {
        return unseen || super.isGhostMode();
    }

    /**
     * A shout, as the player's Q does it: the words big over her head, her voice, and a noise the dead hear 30
     * tiles off (IsoGameCharacter.Callout).
     */
    public void shout(String line, boolean noise) {
        if (line != null && !line.isBlank()) SayShout(line);
        try {
            playerVoiceSound("ShoutHey");
        } catch (RuntimeException ignored) {
            // no voice for her body: the words and the noise still go
        }
        if (noise) {
            zombie.WorldSoundManager.instance.addSound(this, (int) Math.floor(getX()), (int) Math.floor(getY()), (int) Math.floor(getZ()),
                30, 30, false, 0f, 1f, false, true, false, false, true);
        }
    }

    /** Waiting about after he turned her down (2026-11-28): no hunger or thirst. */
    public void needNothing() {
        getStats().set(zombie.characters.CharacterStat.HUNGER, 0f);
        getStats().set(zombie.characters.CharacterStat.THIRST, 0f);
    }

    /** Waiting about: asleep at night, up in the morning (the bridge says which it is). */
    public void sleepOnSchedule(boolean night) {
        if (night && !sleepingNow() && care.job == NpcCare.Job.NONE) {
            if (getStats().get(zombie.characters.CharacterStat.FATIGUE) < 0.7f) getStats().set(zombie.characters.CharacterStat.FATIGUE, 0.7f);
            sleep();
        } else if (!night && sleepingNow()) {
            wakeFor("morning");
        }
    }

    /** True while this character's shout (the Q key) is still on screen: the bridge sees the start of it. */
    public static boolean isShouting(IsoGameCharacter who) {
        return who != null && who.callOut;
    }

    public void halt() {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        stopPath("halted");
        ride.stayIn();               // "wait" in the car: she stays in it
        // "Fight it, then wait" keeps the post she was told to hold, not where the fight ended.
        if (!postSet || !foughtFromPost) setPost();
        foughtFromPost = false;
    }

    /**
     * Holding back (2026-12-14: told again and again to stop fighting and come, more kept coming and she kept
     * fighting): he told her to follow, run or stop fighting. She takes on only one right on her, and after it goes
     * after no next one unless that one is right on her too. It ends when he asks her to fight, or once no zombie
     * she sees has been within HOLD_BACK_CLEAR_TILES for HOLD_BACK_QUIET_SECONDS.
     */
    public void setHoldBack(boolean on) {
        if (on != holdBack) System.out.println("[LLMNPC] fight: holding back " + (on ? "starts" : "ends: he asked her to fight"));
        holdBack = on;
        holdBackQuiet = 0;
    }

    public boolean holdingBack() {
        return holdBack;
    }

    /** Holding back, or passive with nothing on the player: in a fight she only takes on what is right on her. */
    private boolean restrained() {
        return holdBack || (stance() == 0 && !zombieOnPlayer());
    }

    private void countHoldBack() {
        if (!holdBack) return;
        if (nearestZombie(HOLD_BACK_CLEAR_TILES) != null) {
            holdBackQuiet = 0;
        } else if ((holdBackQuiet += frameSeconds()) >= HOLD_BACK_QUIET_SECONDS) {
            holdBack = false;
            System.out.println("[LLMNPC] fight: holding back ends: quiet");
        }
    }

    /** "passive", "default" or "aggressive": how she takes zombies on when no order says otherwise. */
    public void setFightStance(String name) {
        fightStance = "passive".equals(name) ? 0 : "aggressive".equals(name) ? 2 : 1;
    }

    /**
     * Her setting as it counts right now. Passive is for going about with him (2026-12-16: the default now;
     * following, she kept hunting once a fight had begun); holding a place (waiting, at home, on a job there) she
     * defends it as the active setting does.
     */
    private int stance() {
        return fightStance == 0 && followTarget == null && !ride.seated() ? 1 : fightStance;
    }

    public String fightStanceName() {
        return fightStance == 0 ? "passive" : fightStance == 2 ? "aggressive" : "default";
    }

    /** Where she was told to stay: aggressive, she patrols around it. */
    private void setPost() {
        postSet = true;
        postX = getX();
        postY = getY();
        postZ = getZ();
        patrolIn = PATROL_EVERY_SECONDS;
    }

    /** Passive: whether a zombie she can see is right on the player. */
    private boolean zombieOnPlayer() {
        IsoPlayer player = IsoPlayer.players[0];
        if (player == null || player.isDead()) return false;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && !zombie.isProne()
                    && zombie.DistTo(player) <= PLAYER_GUARD_TILES && ruleAllows(zombie)) {
                return true;
            }
        }
        return false;
    }

    /** How far she goes to take a zombie on in a fight she started herself: aggressive, much further. */
    private float huntTiles() {
        return fightStance == 2 ? HUNT_TILES : ENGAGE_TILES;
    }

    /** Whether to take a zombie on by reflex, by her fight setting. */
    private boolean shouldEngage() {
        if (nearestZombie(DEFEND_TRIGGER_TILES) != null) return true;   // one on her: always
        if (holdBack) return false;                                      // he wants her moving, not fighting
        if (stance() == 0) return zombieOnPlayer();
        boolean usual = zombieComingFor(loadedGun() != null ? shootRange() : AWARE_TILES)
            || nearestDowned(finishReach()) != null;
        if (fightStance == 2) return usual || zombieComingFor(Math.max(HUNT_TILES, loadedGun() != null ? shootRange() : 0));
        return usual;
    }

    /**
     * The player just gave an order: for this long it outranks her own judgement,
     * except in a real emergency. Insisting (saying it again) narrows that to near death.
     */
    public void prioritize(double seconds, boolean insist) {
        orderHoldSeconds = (float) seconds;
        orderInsisted = insist;
    }

    public void setWantRun(boolean run) {
        wantRun = run;
    }

    public String status() {
        return String.format(
            "%s path=%s justMoved=%s alpha=%.2f seen=%s culled=%s square=%s stalls=%d err=%s",
            lastResult, getPath2() != null, isJustMoved(), getAlpha(0), isVisibleToPlayer[0],
            isSceneCulled(), getCurrentSquare() != null, stalls, lastError);
    }

    /** The engine's own line-of-sight test, from her square rather than the user's view. */
    public boolean hasClearLine(IsoMovingObject other) {
        IsoGridSquare mine = getCurrentSquare();
        IsoGridSquare theirs = other.getCurrentSquare();
        if (mine == null || theirs == null) {
            return false;
        }
        LosUtil.TestResults result = LosUtil.lineClear(getCell(), mine.getX(), mine.getY(), mine.getZ(),
            theirs.getX(), theirs.getY(), theirs.getZ(), false);
        return result != LosUtil.TestResults.Blocked;
    }

    /** Her, down or gone: zombies do not spot her (ZombieIgnoreDowned). Never throws. */
    public static boolean hiddenFromZombies(Object other) {
        return other instanceof NpcBody body && body.down.active();
    }

    /** Answers IsoZombie.isTargetVisible; see ZombieSight. */
    public static boolean zombieCanSeeTarget(IsoZombie zombie, boolean engineAnswer) {
        if (zombie.getTarget() instanceof NpcBody body) {
            return !body.down.active() && body.hasClearLine(zombie);
        }
        return engineAnswer;
    }

    /**
     * Replaces the engine's version, which reads the user's sight data because
     * she shares player index 0. That left zombies blind to her outside that
     * view, and it changed the user's render alpha and game speed.
     */
    @Override
    public void updateLOS() {
        spottedList.clear();
        spottedList.add(this);
        companions.clear();
        stats.setLastNumberChasingZombies(stats.numChasingZombies);
        stats.numChasingZombies = 0;
        if (getCurrentSquare() == null) {
            return;
        }
        float range = GameTime.getInstance().getViewDist();
        ArrayList<IsoZombie> zombies = getCell().getZombieList();
        for (int i = 0; i < zombies.size(); i++) {
            IsoZombie zombie = zombies.get(i);
            // Another mod's companion in a zombie's body is a person to her, not one of the dead (OtherNpcs).
            if (OtherNpcs.is(zombie)) {
                if (DistTo(zombie) <= range) {
                    companions.add(zombie);
                }
                continue;
            }
            if (DistTo(zombie) <= range && hasClearLine(zombie)) {
                TestZombieSpotPlayer(zombie);
                spottedList.add(zombie);
            }
        }
        updateSharedView(zombies, range);
        if (fighting) {
            spottedList.addAll(sharedSeen);   // a fight he ordered goes after what he sees too
        }
    }

    private final ArrayList<IsoZombie> sharedSeen = new ArrayList<>();

    /** The zombies the player sees and she does not, while he is within SHARE_TILES on her floor. */
    private void updateSharedView(ArrayList<IsoZombie> zombies, float range) {
        sharedSeen.clear();
        IsoPlayer player = IsoPlayer.players[0];   // getInstance() is whoever is updating: her, in her own update
        if (player == null || player == this || player.isDead() || !sameFloor(player) || DistTo(player) > SHARE_TILES) {
            return;
        }
        int index = player.getPlayerNum();
        for (int i = 0; i < zombies.size(); i++) {
            IsoZombie zombie = zombies.get(i);
            if (zombie.isDead() || OtherNpcs.is(zombie) || spottedList.contains(zombie) || player.DistTo(zombie) > range) continue;
            IsoGridSquare square = zombie.getCurrentSquare();
            if (square != null && square.isCanSee(index)) sharedSeen.add(zombie);
        }
    }

    /** How the last order ended, or what she is doing about it. */
    public String result() {
        return lastResult;
    }

    /** A zombie in her sight now (the fight at her house keeps her at it while she sees one, 2026-11-29). */
    public boolean seesZombie() {
        return zombieInSight();
    }

    /** Running from them: the story leaves her to it. */
    public boolean fleeingNow() {
        return fleeing;
    }

    private final Surroundings surroundings = new Surroundings();
    // Eating, drinking, sleeping and her weapon in hand (NpcCare).
    private final NpcCare care = new NpcCare(this);
    // How she fights when no order says otherwise (Options, 2026-11-08): 0 passive, 1 default, 2 aggressive.
    private int fightStance = 0;
    private boolean holdBack;
    private float holdBackQuiet;
    private static final float HOLD_BACK_CLEAR_TILES = 10.0f;
    private static final float HOLD_BACK_QUIET_SECONDS = 30.0f;
    private static final float HUNT_TILES = 15.0f;          // aggressive: any zombie she sees this close
    private static final float PLAYER_GUARD_TILES = 3.0f;   // passive: one this close to the player is hers too
    private static final float PATROL_RADIUS_TILES = 7.0f;  // aggressive, told to stay: she walks around her post
    private static final float PATROL_EVERY_SECONDS = 20.0f;
    private boolean postSet;
    private float postX, postY, postZ;
    private boolean patrolWalking;
    private boolean foughtFromPost;
    private float patrolBlockedFor;   // a patrol walk failed: try again after this   // a fight order since the post was set: "wait" after it keeps the post
    private float patrolIn = PATROL_EVERY_SECONDS;

    /** Buildings, doors, containers, bodies and vehicles around her; see Surroundings. */
    public String surroundings(IsoGameCharacter player) {
        return surroundings.scan(this, player);
    }

    /** A crowbar she carries (not broken), or null. */
    public InventoryItem crowbar() {
        for (InventoryItem item : allItems()) {
            if (item.hasTag(zombie.scripting.objects.ItemTag.CROWBAR) && !item.isBroken()) return item;
        }
        return null;
    }

    public boolean hasCrowbar() {
        return crowbar() != null;
    }

    /** Pry open the door or window a scan key names ("d10225_12697_0_door1"). Results: forcing, then
     * forced; or force_not_locked, force_no_crowbar, force_invalid, force_unreachable, force_failed, force_gone. */
    public void forceOpen(String key) {
        cancelOrders();
        followTarget = null;
        walkOrder = false;
        retryIn = 0;
        failures = 0;
        forceTarget = findPortal(key);
        forceSeconds = 0;
        forceWalks = 0;
        if (forceTarget == null) {
            stopPath("force_gone");
            return;
        }
        if (!(forceTarget instanceof zombie.iso.objects.IForceablePortal portal) || portal.isNotValidForForcing()) {
            stopPath("force_invalid");
            return;
        }
        if (!portal.isLocked()) {
            stopPath("force_not_locked");
            return;
        }
        InventoryItem bar = crowbar();
        if (bar == null) {
            stopPath("force_no_crowbar");
            return;
        }
        if (getPrimaryHandItem() != bar) {
            setPrimaryHandItem(bar);
            setSecondaryHandItem(bar.isTwoHandWeapon() ? bar : null);
            resetEquippedHandsModels();
        }
        forcing = true;
        stopPath("forcing");
    }

    /** The door or window a scan key names: its square, then the n-th door (or window) on it. */
    private IsoObject findPortal(String key) {
        if (key == null || !key.startsWith("d")) return null;
        String[] parts = key.substring(1).split("_");
        if (parts.length < 4) return null;
        try {
            IsoGridSquare square = getCell().getGridSquare(Integer.parseInt(parts[0]), Integer.parseInt(parts[1]), Integer.parseInt(parts[2]));
            if (square == null) return null;
            boolean window = parts[3].startsWith("window");
            int wanted = Integer.parseInt(parts[3].replaceAll("[^0-9]", "")), seen = 0;
            var objects = square.getObjects();
            for (int i = 0; i < objects.size(); i++) {
                IsoObject o = objects.get(i);
                boolean isDoor = o instanceof zombie.iso.objects.IsoDoor || o instanceof zombie.iso.objects.IsoThumpable t && t.isDoor();
                boolean isWindow = o instanceof zombie.iso.objects.IsoWindow || o instanceof zombie.iso.objects.IsoThumpable t2 && t2.isWindow();
                if ((window ? isWindow : isDoor) && ++seen == wanted) return o;
            }
        } catch (RuntimeException e) {
            return null;
        }
        return null;
    }

    private void steerForce() {
        IsoObject object = forceTarget;
        if (object == null || object.getSquare() == null || !(object instanceof zombie.iso.objects.IForceablePortal portal)) {
            endForce("force_gone");
            return;
        }
        boolean inState = isCurrentState(zombie.ai.states.ForceOpenState.instance());
        if (!portal.isLocked() && !inState) {
            endForce("forced");
            return;
        }
        if ((forceSeconds += frameSeconds()) > FORCE_MOST_SECONDS) {
            if (inState) zombie.ai.states.ForceOpenState.instance().forceStopped(this);
            endForce("force_failed");
            return;
        }
        boolean reach = object instanceof zombie.iso.objects.interfaces.GridSquareEdgeElement edge
            && IsoGridSquare.isWithinReachOfCharacter(this, edge);
        if (!reach && !inState) {
            if (walking) return;
            if (forceWalks >= 3) {
                endForce("force_unreachable");
                return;
            }
            // Her side of it: the square in front of the edge it stands on, or the one behind.
            IsoGridSquare a = object.getSquare();
            boolean north = object instanceof zombie.iso.objects.IsoDoor d ? d.getNorth()
                : object instanceof zombie.iso.objects.IsoWindow w ? w.isNorth()
                : object instanceof zombie.iso.objects.IsoThumpable t && t.getNorth();
            IsoGridSquare b = north ? getCell().getGridSquare(a.getX(), a.getY() - 1, a.getZ()) : getCell().getGridSquare(a.getX() - 1, a.getY(), a.getZ());
            IsoGridSquare mine = getCurrentSquare();
            IsoGridSquare spot = b != null && mine != null && (mine.getBuildingDef() == b.getBuildingDef()) ? b : a;
            if (forceWalks % 2 == 1 && b != null) spot = spot == a ? b : a;   // the other side next time
            forceWalks++;
            goalX = spot.getX() + 0.5f;
            goalY = spot.getY() + 0.5f;
            goalZ = spot.getZ();
            startPath();
            lastResult = "forcing";
            getPathFindBehavior2().pathToLocationF(goalX, goalY, goalZ);
            return;
        }
        if (walking) stopPath("forcing");
        if (!inState) {
            faceThisObject(object);
            forceOpenWindowOrDoor(object);
        }
    }

    /** One try, as vanilla's ISForceOpen:attempt: "success", "fail" or "struggle". */
    private String forceAttempt() {
        if (!(forceTarget instanceof zombie.iso.objects.IForceablePortal portal)) return "fail";
        InventoryItem tool = getPrimaryHandItem();
        boolean reach = forceTarget instanceof zombie.iso.objects.interfaces.GridSquareEdgeElement edge
            && IsoGridSquare.isWithinReachOfCharacter(this, edge);
        if (tool == null || !tool.hasTag(zombie.scripting.objects.ItemTag.CROWBAR) || tool.isBroken()
                || portal.isNotValidForForcing() || !reach) return "fail";
        if (!portal.isLocked()) return "success";
        exertForForcing();
        portal.forceStruggleDamage(this);
        if (portal.isNotValidForForcing()) return "fail";
        if (zombie.core.random.Rand.Next(100) < 10) {
            portal.failForceOpen(this);
            return "fail";
        }
        int least = Math.max(1, getPerkLevel(PerkFactory.Perks.Strength));
        if (zombie.core.random.Rand.Next(100) < Math.max(least, getBaseForceOpenChance() + portal.getBaseForceOpenChance(this))) return "success";
        return "struggle";
    }

    private void endForce(String result) {
        forcing = false;
        forceTarget = null;
        System.out.println("[LLMNPC] force open: " + result);
        stopPath(result);
    }

    /** Tests only: how long she backs off before patience sends her in (9 s in play). */
    public void setPatienceForTests(float seconds) {
        patienceSeconds = seconds > 0 ? seconds : PATIENCE_SECONDS;
    }

    /** The square the player points at as he speaks: listed in her next scans whatever the caps. */
    public void attend(int x, int y, int z) {
        surroundings.attend(x, y, z);
    }

    /** Which parts of the last surroundings scan finished (see Surroundings.coverage). */
    public String scanCoverage() {
        return surroundings.coverage();
    }

    /** The way a character faces, as the engine's compass name (N, NE, ... NW). */
    public String facingOf(IsoGameCharacter character) {
        return character.getDir() == null ? "" : character.getDir().name();
    }

    /** Zombies she can see now, as "id:x:y;id:x:y", for the brain's perception. */
    public String seenZombies() {
        StringBuilder out = new StringBuilder();
        int listed = 0;
        List<IsoMovingObject> known = new ArrayList<>(spottedList);
        for (IsoZombie zombie : sharedSeen) {
            if (!known.contains(zombie)) known.add(zombie);   // the player's view, shared while he is close
        }
        for (IsoMovingObject seen : known) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && listed < MAX_REPORTED_ZOMBIES) {
                out.append(System.identityHashCode(zombie)).append(':').append(zombie.getX()).append(':')
                    .append(zombie.getY()).append(';');
                listed++;
            }
        }
        return out.toString();
    }

    private void startPath() {
        walking = true;
        lastResult = "walking";
    }

    private void stopPath(String result) {
        walking = false;
        detour = false;
        backing = false;
        sidestepping = false;
        lastResult = result;
        getPathFindBehavior2().cancel();
        setPath2(null);
        setMoving(false);
        vars.justMoved = false;
        vars.running = false;
    }

    /**
     * "hold_fire,targets_in=x1:y1:x2:y2", or empty to clear. Unknown parts are ignored:
     * the brain checks rules before sending them.
     */
    public void setRules(String text) {
        holdFire = false;
        targetArea = null;
        guardOrder = false;
        if (text == null) {
            return;
        }
        for (String part : text.split(",")) {
            if (part.equals("hold_fire")) {
                holdFire = true;
            } else if (part.equals("guard")) {
                guardOrder = true;
            } else if (part.startsWith("targets_in=")) {
                String[] numbers = part.substring("targets_in=".length()).split(":");
                if (numbers.length == 4) {
                    try {
                        targetArea = new float[] {Float.parseFloat(numbers[0]), Float.parseFloat(numbers[1]),
                            Float.parseFloat(numbers[2]), Float.parseFloat(numbers[3])};
                    } catch (NumberFormatException e) {
                        targetArea = null;
                    }
                }
            }
        }
    }

    public String rules() {
        String area = targetArea == null ? "" : String.format("targets_in=%.0f:%.0f:%.0f:%.0f",
            targetArea[0], targetArea[1], targetArea[2], targetArea[3]);
        return (holdFire ? "hold_fire" + (area.isEmpty() ? "" : ",") : "") + area + (guardOrder ? ",guard" : "");
    }

    /**
     * A zombie on the other side of a wall from her: she inside a house and it outside (or in another house), or
     * the other way round, and not right beside her with nothing between. Not a target: one bashing the glass
     * from outside had her raise the bat and go back and forth at the window (2026-11-28). Once it is in,
     * or next to her through an open door or a broken window, it counts again.
     */
    private boolean behindWalls(IsoZombie zombie) {
        IsoGridSquare mine = getCurrentSquare(), theirs = zombie.getCurrentSquare();
        if (mine == null || theirs == null) return false;
        Object myHouse = mine.getRoom() == null ? null : mine.getRoom().getBuilding();
        Object itsHouse = theirs.getRoom() == null ? null : theirs.getRoom().getBuilding();
        if (myHouse == itsHouse) return false;                 // both outdoors, or both in the same house
        if (Math.abs(mine.getX() - theirs.getX()) <= 1 && Math.abs(mine.getY() - theirs.getY()) <= 1
                && mine.getZ() == theirs.getZ() && !mine.isBlockedTo(theirs)) {
            return false;                                       // right beside her, nothing between
        }
        return true;
    }

    /** A zombie outside her target area is left alone, unless it is right on her; one behind walls too. */
    private boolean ruleAllows(IsoZombie zombie) {
        // A fight for one marked zombie: only that one, and any that is right on her.
        if (wantedTarget != null && zombie != wantedTarget && DistTo(zombie) > RULE_THREAT_TILES) return false;
        return !behindWalls(zombie) && inTargetArea(zombie);
    }

    /** Inside the area her order names, when it names one; one right on her counts wherever it is. */
    private boolean inTargetArea(IsoZombie zombie) {
        if (targetArea == null || DistTo(zombie) <= RULE_THREAT_TILES) {
            return true;
        }
        return zombie.getX() >= targetArea[0] && zombie.getX() < targetArea[2]
            && zombie.getY() >= targetArea[1] && zombie.getY() < targetArea[3];
    }

    private IsoZombie nearestZombie(float range) {
        IsoZombie nearest = null;
        float best = range;
        for (IsoMovingObject seen : spottedList) {
            // A skipped target is still a threat once it is within arm's reach.
            if (seen instanceof IsoZombie zombie
                && (zombie != ignoredTarget || (DistTo(zombie) <= BLOCKING_TILES && !zombie.isProne()))
                && !zombie.isDead() && sameFloor(zombie) && DistTo(zombie) <= best && ruleAllows(zombie)) {
                nearest = zombie;
                best = DistTo(zombie);
            }
        }
        return nearest;
    }

    /**
     * What to hit: a standing zombie that can reach her comes before a downed one,
     * however close the downed one is. A zombie on the ground cannot bite from there,
     * one on her flank can. Otherwise the nearest.
     */
    private IsoZombie pickTarget(float range) {
        IsoZombie nearest = nearestZombie(range);
        if (nearest == null || !nearest.isProne()) {
            return nearest;
        }
        IsoZombie standing = null;
        float best = Math.min(range, reach() + STANDING_THREAT_EXTRA_TILES);
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && !zombie.isProne()
                    && sameFloor(zombie) && DistTo(zombie) <= best && ruleAllows(zombie)) {
                standing = zombie;
                best = DistTo(zombie);
            }
        }
        return standing != null ? standing : nearest;
    }

    /**
     * Her swing distances come from the weapon in her hands, as a player learns their
     * weapon's reach. From the author's recordings with the bat (reach 1.25): swings started at
     * about 1.9 tiles, reach plus the ground a zombie covers during the wind-up.
     */
    private float swingStartTiles() {
        return reach() + WINDUP_LEAD_TILES;
    }

    /** Walking backwards she gives ground during the wind-up, so the zombie closes less. */
    private float swingBackingTiles() {
        return reach() + WINDUP_LEAD_BACKING_TILES;
    }

    /** Closer than her reach she is crowded: she steps back before the next swing. */
    private float tooCloseTiles() {
        return Math.max(reach(), minReach() + 0.4f);
    }

    /** Inside this, stepping back cannot get her clear: she hits. */
    private float onHerTiles() {
        return minReach() + 0.3f;
    }

    /** Inside a weapon's minimum range the engine turns any swing into a shove. */
    private float minReach() {
        return getPrimaryHandItem() instanceof HandWeapon weapon ? weapon.getMinRange() : 0.0f;
    }

    private float reach() {
        if (getPrimaryHandItem() instanceof HandWeapon weapon && weapon.isAimedFirearm()) {
            return GUN_SHOVE_REACH_TILES;    // up close a gun is a shove, not a 15-tile "reach"
        }
        return getPrimaryHandItem() instanceof HandWeapon weapon ? weapon.getMaxRange(this) : BARE_HANDS_REACH_TILES;
    }

    private HandWeapon gunInHands() {
        return getPrimaryHandItem() instanceof HandWeapon weapon && weapon.isAimedFirearm() ? weapon : null;
    }

    private HandWeapon roundsFor;        // the gun the three below were counted for
    private long roundsAt;
    private int roundsLoose;
    private boolean roundsBoxed;

    /** Her rounds for this gun, counted at most twice a second (it is asked every frame of a fight). */
    private void countRounds(HandWeapon gun) {
        long now = System.currentTimeMillis();
        if (gun == roundsFor && now - roundsAt < 500) return;
        List<String> kinds = NpcAmmo.fitting(gun);
        roundsFor = gun;
        roundsAt = now;
        roundsLoose = NpcAmmo.loose(getInventory(), kinds);
        roundsBoxed = roundsLoose == 0 && NpcAmmo.box(this, kinds) != null;
    }

    /** Loose rounds in her inventory that fit this gun (every kind it takes: NpcAmmo). */
    private int spareRounds(HandWeapon gun) {
        countRounds(gun);
        return roundsLoose;
    }

    /** Whether she has anything to load it with: loose rounds, or a box of them to open. */
    private boolean hasRounds(HandWeapon gun) {
        countRounds(gun);
        return roundsLoose > 0 || roundsBoxed;
    }

    /**
     * Reloading, with the engine's own reload animation, while nothing is close. Her
     * rounds are real items from her inventory; the magazine is treated as part of the
     * gun (no separate magazine to eject and refill).
     */
    private void startReload(HandWeapon gun) {
        reloading = true;
        reloadSeconds = RELOAD_SECONDS + (spareRounds(gun) == 0 ? OPEN_BOX_SECONDS : 0);    // no loose round: a box first
        if (walking) {
            stopPath(lastResult);
        }
        setVariable("PerformingAction", "Reload");
        setVariable("WeaponReloadType", String.valueOf(gun.getWeaponReloadType()));
        setVariable("isLoading", true);
        setVariable("IsPerformingAnAction", true);
    }

    private void steerReload(HandWeapon gun) {
        vars.aiming = false;
        if (nearestStanding(RELOAD_ABORT_TILES) != null) {
            stopReload();                    // one is on her: no time to reload, shove
            return;
        }
        keepAwayWhileBusy("reloading");
        if ((reloadSeconds -= frameSeconds()) > 0) {
            return;
        }
        // One kind a reload, the kind the gun holds now before another that fits. None loose: a box of them is
        // opened (a carton first gives boxes), as a player does with his hands free for a moment.
        List<String> kinds = NpcAmmo.fitting(gun);
        String key = NpcAmmo.carried(getInventory(), kinds);
        for (int opened = 0; key == null && opened < 2; opened++) {
            InventoryItem box = NpcAmmo.box(this, kinds);
            if (box == null || NpcAmmo.open(this, box) == 0) break;
            key = NpcAmmo.carried(getInventory(), kinds);
        }
        int loaded = 0, before = gun.getCurrentAmmoCount();
        for (int need = gun.getMaxAmmo() - before; key != null && need > 0; need--) {
            if (getInventory().RemoveOneOf(key, true) == null) {
                break;
            }
            loaded++;
        }
        if (loaded > 0) NpcAmmo.loaded(gun, key, loaded, before);
        roundsFor = null;                    // counted again
        gun.setCurrentAmmoCount(gun.getCurrentAmmoCount() + loaded);
        gun.setContainsClip(true);
        if (gun.getCurrentAmmoCount() > 0 && !gun.isJammed()) {
            gun.setRoundChambered(true);
        }
        System.out.println("[LLMNPC] reloaded " + loaded + ", " + spareRounds(gun) + " spare");
        stopReload();
    }

    /**
     * She keeps her distance while her hands are busy: a walk away from the nearest,
     * towards open ground, as a player reloads on the move. Nothing close, she stands.
     */
    /**
     * How far off she goes to finish a downed zombie or crawler when nothing stands close:
     * with a gun her whole shooting range, so a crawler at 7 tiles is not left crawling in
     *; with a bat 6.
     */
    /**
     * How far she shoots: the gun's best range for her skill, as vanilla works it out
     * (getMaxSightRange), plus a little where the drop-off is still small, never past the
     * gun's reach. A fixed 8 tiles left a pistol short of its 10 good tiles.
     */
    private float shootRange() {
        HandWeapon gun = gunInHands();
        if (gun == null) {
            return GUN_RANGE_TILES;
        }
        float range = Math.min(gun.getMaxRange(this), gun.getMaxSightRange(this) + GUN_PAST_SIGHT_TILES);
        return Math.max(range, GUN_MIN_TILES + 1.0f);
    }

    /**
     * The game's own chance, 0 to 100, that a shot of hers at this one lands, as she stands now (its distance, her
     * skill, her aim, the light and weather); -1 with no gun or when the game cannot say.
     */
    public float hitChance(IsoMovingObject target) {
        HandWeapon gun = gunInHands();
        if (gun == null || target == null) {
            return -1.0f;
        }
        try {
            return zombie.CombatManager.getInstance().calculateHitChanceData(this, gun, target, distBelow(target)).hitChance();
        } catch (RuntimeException exc) {
            return -1.0f;
        }
    }

    /** For the shot log: what the game's last shot of hers could land on (its own list), each with its chance. */
    private String lastShotOn() {
        StringBuilder out = new StringBuilder("[");
        for (zombie.network.fields.hit.HitInfo hit : getHitInfoList()) {
            IsoMovingObject object = hit.getObject();
            if (out.length() > 1) out.append(' ');
            if (object != null) {
                out.append(String.format(java.util.Locale.ROOT, "%s@%.1f,%.1f:%d", object.getClass().getSimpleName(),
                    object.getX(), object.getY(), hit.chance));
            } else {
                out.append(hit.getWindow() != null ? "window" : "nothing");
            }
        }
        return out.append(']').toString();
    }

    /** The gun's best range for her skill: inside it vanilla gives a bonus, past it a drop-off. */
    private float bestRange() {
        HandWeapon gun = gunInHands();
        if (gun == null) {
            return GUN_RANGE_TILES;
        }
        return Math.max(Math.min(gun.getMaxRange(this), gun.getMaxSightRange(this)), GUN_MIN_TILES + 1.0f);
    }

    /**
     * How far she will fire at this one. Past her best range only at one coming for her or
     * the player: she emptied two magazines at a zombie stuck in a house 11 tiles off,
     * about one shot in eight landing (height test). One that is not coming she walks up to.
     */
    private float fireRange(IsoZombie zombie) {
        IsoMovingObject target = zombie.getTarget();
        boolean coming = zombie.isMoving() && target != null && (target == this || target == followTarget);
        return coming ? shootRange() : bestRange();
    }

    /** She shoots only what she can see: a zombie she remembers behind a wall is faced, not fired at. */
    private boolean canShoot(IsoZombie zombie) {
        // Her own line of fire: a zombie known only through the player's eyes is gone to, not shot at
        // (90 shotgun shots through a kitchen wall, 0 hits, 2026-11-14).
        return !holdFire && ruleAllows(zombie) && spottedList.contains(zombie) && !sharedSeen.contains(zombie)
            && DistTo(zombie) > GUN_MIN_TILES && DistTo(zombie) <= fireRange(zombie);
    }

    private float finishReach() {
        return gunInHands() != null ? GUN_RANGE_TILES : FINISH_REACH_TILES;
    }

    /** On a floor below hers (not the stairs to her own). */
    private boolean isBelow(IsoMovingObject other) {
        return getZ() - other.getZ() >= SAME_FLOOR_GAP;
    }

    /** How far off one below her is, a floor counting three tiles, as the game's own shots count it. */
    private float distBelow(IsoMovingObject other) {
        float dz = (getZ() - other.getZ()) * 3.0f;
        return (float) Math.sqrt(DistToSquared(other) + dz * dz);
    }

    /** How near under her wall one has to be for her to know of it unseen, and how far along the edge she goes for it. */
    private static final float UNDER_WALL_TILES = 10.0f;
    private static final int EDGE_REACH_TILES = 12;
    private static final float EDGE_LOOK_SECONDS = 2.0f;
    private float edgeLookIn;
    private boolean edgeWalking;

    /**
     * From a height, none in sight: the ones her shots drew stand under her wall, where the edge she stands on hides
     * them (2026-12-16, the roof ambush: the last one waited at the foot of the ladder, the fight ended "none left",
     * and she climbed down onto it). She hears them down there, so she goes along the edge to where she has a line
     * on the nearest. True while she is on her way.
     */
    private boolean stepToSeeBelow() {
        if (edgeWalking) {
            if (walking) {
                return true;
            }
            edgeWalking = false;
        }
        if ((edgeLookIn -= frameSeconds()) > 0) {
            return false;
        }
        edgeLookIn = EDGE_LOOK_SECONDS;
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) {
            return false;
        }
        IsoZombie hidden = null;
        float best = UNDER_WALL_TILES * UNDER_WALL_TILES;
        java.util.ArrayList<IsoZombie> all = getCell().getZombieList();
        for (int i = 0; i < all.size(); i++) {
            IsoZombie zombie = all.get(i);
            if (zombie.isDead() || OtherNpcs.is(zombie) || !isBelow(zombie) || !inTargetArea(zombie)) {
                continue;
            }
            float gap = DistToSquared(zombie);
            IsoGridSquare at = zombie.getCurrentSquare();
            if (gap < best && at != null && at.getRoom() == null && !hasClearLine(zombie)) {
                hidden = zombie;
                best = gap;
            }
        }
        if (hidden == null) {
            return false;
        }
        IsoGridSquare spot = lookoutFor((int) Math.floor(hidden.getX()), (int) Math.floor(hidden.getY()),
            (int) Math.floor(hidden.getZ()), mine, 1, EDGE_REACH_TILES);
        if (spot == null || spot == mine) {
            return false;
        }
        System.out.println("[LLMNPC] edge: to " + spot.getX() + "," + spot.getY() + " for one under the wall at "
            + (int) hidden.getX() + "," + (int) hidden.getY());
        startPath();
        getPathFindBehavior2().pathToLocationF(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ());
        edgeWalking = true;
        return true;
    }

    private boolean targetBelow(IsoZombie zombie, float range) {
        // The walls rule is for the ground (one at the glass she cannot get at): from an upstairs window she has
        // a line on the ones outside, and an ordered fight shoots them (2026-12-17: "none in sight" at the window).
        return zombie != null && !zombie.isDead() && isBelow(zombie) && spottedList.contains(zombie)
            && !sharedSeen.contains(zombie) && inTargetArea(zombie) && distBelow(zombie) <= range;
    }

    /** The nearest zombie she sees herself on a floor below, a standing one before one lying down. */
    private IsoZombie nearestBelow(float range) {
        IsoZombie nearest = null;
        float best = Float.MAX_VALUE;
        for (IsoMovingObject seen : spottedList) {
            if (!(seen instanceof IsoZombie zombie) || !targetBelow(zombie, range)) continue;
            float gap = distBelow(zombie) + (zombie.isProne() ? 100.0f : 0.0f);
            if (gap < best) {
                nearest = zombie;
                best = gap;
            }
        }
        return nearest;
    }

    /**
     * From a height (a roof, an upper floor) with a gun, on an ordered fight: the ones on the ground below cannot
     * get to her and she cannot walk to them, so she stands where she is and shoots the ones in range, gun up at
     * the nearest while it is still too far (roof ambush, 2026-12-16: every target check was her own floor
     * only, and from a roof a fight ended "no zombies in sight").
     */
    private void shootBelow(IsoZombie nearest, HandWeapon loaded) {
        if (walking && !windowWalk) {
            stopPath(fightResult());
        }
        lastResult = fightResult();
        float range = shootRange();
        // The one in her sights is kept while it can still be shot: switching starts her aim again.
        IsoZombie sights = aimTarget;
        IsoZombie target = sights != nearest && targetBelow(sights, range) && (!sights.isProne() || nearest.isProne())
            ? sights : nearest;
        if (loaded != null && !holdFire && distBelow(target) <= range) {
            if (openWindowFor(target)) {
                return;
            }
            shoot(target);
            return;
        }
        aimTarget = null;
        vars.aiming = aimRaised = true;
        face(target);
    }

    private final java.util.Set<IsoWindow> windowsLeftShut = new java.util.HashSet<>();
    private final java.util.Set<IsoWindow> windowsWalkedTo = new java.util.HashSet<>();
    private static final float WINDOW_ARM_TILES = 2.0f;
    private static final float WINDOW_ROOM_TILES = 8.0f;
    /** Walking up to a shut window across the room, to open it before she shoots through it. */
    private boolean windowWalk;

    /**
     * Shooting out of a room, the window her shot would go through is opened first, as a person would (2026-12-17:
     * her first shot from upstairs went through the pane and broke it, in his own house). From across the room
     * she walks up to it first (the same day: two tiles back from it, she shot through the glass). True while she
     * walks to it and for the frame she opens it. One that will not open (nailed shut, boarded) is left, and the
     * shot goes through the glass.
     */
    private boolean openWindowFor(IsoZombie target) {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null || mine.getRoom() == null) {
            windowWalk = false;
            return false;
        }
        float dx = target.getX() - getX();
        float dy = target.getY() - getY();
        float length = (float) Math.hypot(dx, dy);
        // The first window her line to it crosses in this room.
        IsoWindow window = null;
        IsoGridSquare at = mine;
        IsoGridSquare inside = mine;
        float reach = 0;
        for (float along = 0.25f; window == null && along <= WINDOW_ROOM_TILES && along < length; along += 0.25f) {
            reach = along;
            inside = at;
            IsoGridSquare next = getCell().getGridSquare((int) Math.floor(getX() + dx / length * along),
                (int) Math.floor(getY() + dy / length * along), mine.getZ());
            if (next == null || next == at) {
                continue;
            }
            window = at.getWindowTo(next);
            if (window == null && next.getX() != at.getX() && next.getY() != at.getY()) {
                // across a corner: by either side of it
                for (IsoGridSquare corner : new IsoGridSquare[]{getCell().getGridSquare(next.getX(), at.getY(), at.getZ()),
                        getCell().getGridSquare(at.getX(), next.getY(), at.getZ())}) {
                    if (window == null && corner != null) {
                        window = at.getWindowTo(corner) != null ? at.getWindowTo(corner) : corner.getWindowTo(next);
                    }
                }
            }
            at = next;
        }
        if (window == null || window.IsOpen() || window.isSmashed() || windowsLeftShut.contains(window)) {
            windowWalk = false;
            return false;
        }
        if (window.isPermaLocked() || window.isBarricaded()) {
            windowsLeftShut.add(window);
            windowWalk = false;
            return false;
        }
        if (reach > WINDOW_ARM_TILES) {
            // Across the room from it: up to it first, once. If she cannot get there, the shot goes through it.
            if (windowWalk && walking) {
                return true;
            }
            if (!windowsWalkedTo.add(window) || !inside.isFree(false)) {
                windowsLeftShut.add(window);
                windowWalk = false;
                return false;
            }
            System.out.println("[LLMNPC] window: up to the one at " + window.getSquare().getX() + "," + window.getSquare().getY()
                + " to open it before she shoots");
            windowWalk = true;
            startPath();
            lastResult = fightResult();
            getPathFindBehavior2().pathToLocationF(inside.getX() + 0.5f, inside.getY() + 0.5f, inside.getZ());
            return true;
        }
        windowWalk = false;
        if (walking) {
            stopPath(fightResult());
        }
        faceThisObject(window);
        window.ToggleWindow(this);
        if (!window.IsOpen()) {
            windowsLeftShut.add(window);
            return false;
        }
        System.out.println("[LLMNPC] window: opened the one at " + window.getSquare().getX() + "," + window.getSquare().getY()
            + " to shoot from");
        return true;
    }

    private void keepAwayWhileBusy(String result) {
        IsoZombie near = nearestStanding(RELOAD_KEEP_AWAY_TILES);
        if (near != null) {
            if (!walking || (repathIn -= frameSeconds()) <= 0) {
                double heading = escapeHeading();
                if (Double.isNaN(heading)) {
                    heading = Math.atan2(getY() - near.getY(), getX() - near.getX());
                }
                repathIn = RELOAD_REPATH_SECONDS;
                backing = false;
                startPath();
                lastResult = result;
                getPathFindBehavior2().pathToLocationF(getX() + (float) (Math.cos(heading) * RELOAD_WALK_TILES),
                    getY() + (float) (Math.sin(heading) * RELOAD_WALK_TILES), getZ());
            }
        } else if (walking) {
            stopPath(result);
        }
    }

    /** Clearing a jam with vanilla's racking animation, as ISRackFirearm does. */
    private void startRack(HandWeapon gun) {
        racking = true;
        rackSeconds = RACK_SECONDS;
        if (walking) {
            stopPath(lastResult);
        }
        setVariable("PerformingAction", "Reload");
        setVariable("WeaponReloadType", String.valueOf(gun.getWeaponReloadType()));
        setVariable("isRacking", true);
        setVariable("IsPerformingAnAction", true);
    }

    private void steerRack(HandWeapon gun) {
        vars.aiming = false;
        if (nearestStanding(RELOAD_ABORT_TILES) != null) {
            stopRack();                      // one is on her: no time, shove
            return;
        }
        keepAwayWhileBusy("racking");
        if ((rackSeconds -= frameSeconds()) > 0) {
            return;
        }
        // Vanilla's ISRackFirearm.rackBullet. checkUnJam is true when the jam did NOT clear;
        // the stuck round is lost; the next one is fed from the magazine, which can jam again.
        String outcome;
        if (gun.haveChamber()) {
            if (gun.isJammed() && gun.checkUnJam(this)) {
                outcome = "still jammed";
            } else {
                gun.setRoundChambered(false);
                gun.setJammed(false);
                if (gun.getCurrentAmmoCount() >= gun.getAmmoPerShoot()) {
                    gun.setRoundChambered(true);
                    gun.setCurrentAmmoCount(gun.getCurrentAmmoCount() - gun.getAmmoPerShoot());
                    if (gun.getJamGunChance() > 0) {
                        gun.checkJam(this, true);
                    }
                }
                outcome = gun.isJammed() ? "jammed again closing the slide" : "cleared";
            }
        } else {
            gun.setJammed(false);
            outcome = "cleared";
        }
        System.out.println("[LLMNPC] racked: " + outcome + ", " + gun.getCurrentAmmoCount() + " in the gun");
        stopRack();
    }

    private void stopRack() {
        racking = false;
        if (getPrimaryHandItem() instanceof HandWeapon held) NpcAmmo.racked(held);
        clearVariable("PerformingAction");
        clearVariable("WeaponReloadType");
        setVariable("isRacking", false);
        setVariable("IsPerformingAnAction", false);
    }

    private void stopReload() {
        reloading = false;
        if (getPrimaryHandItem() instanceof HandWeapon held) NpcAmmo.racked(held);   // her loading stroke is over too
        clearVariable("PerformingAction");
        clearVariable("WeaponReloadType");
        setVariable("isLoading", false);
        setVariable("IsPerformingAnAction", false);
    }

    /** The gun in her hands if it can fire now: loaded and not jammed. */
    private HandWeapon loadedGun() {
        if (getPrimaryHandItem() instanceof HandWeapon weapon && weapon.isAimedFirearm() && !weapon.isJammed()
                && (weapon.getCurrentAmmoCount() > 0 || weapon.isRoundChambered())) {
            return weapon;
        }
        return null;
    }

    /**
     * Lua files whose event listeners are skipped when she is a participant: mods proven to
     * break on her. Everything else, vanilla and other mods, runs for her as for a player.
     * Traits As Skills keeps per-player progression set up at character creation, which she
     * never had; its XP listeners errored on her gunshots.
     */
    // The engine keeps only a listener's bare file name, so mods are named by their files
    // (check them unique across the installed workshop mods). Empty for now: Traits As
    // Skills was here (its 14 files, ISTASCharacterInfo.lua ... TASXPSystem.lua) until she
    // got her own username; its errors came from sharing the player's.
    private static final java.util.Set<String> BLOCKED_LISTENER_FILES = java.util.Set.of();
    private static final java.util.Set<String> eventsSeenWithHer = java.util.concurrent.ConcurrentHashMap.newKeySet();
    private static boolean eventGuardBroken;

    /**
     * Her blows and shots pass the player by, and his pass her by (2027-01-01). With co-op PvP left on by another
     * mod (Last Ones Standing does, for its hostile people), her swing at a zombie beside him landed on him too.
     * The game asks the WeaponHitCharacter hook before it does any damage, and any answer but "no listeners" means
     * no hit: a Lua listener would cancel every blow in the game, so the answer is given here, for the two of them only.
     */
    public static boolean passesBy(zombie.Lua.Event event, Object[] params) {
        if (event == null || params == null || params.length < 2 || !"WeaponHitCharacter".equals(event.name)) {
            return false;
        }
        Object a = params[0], b = params[1];
        return (a instanceof NpcBody && realPlayer(b)) || (b instanceof NpcBody && realPlayer(a));
    }

    /** One of the people at the keyboard: other mods' people can be IsoPlayers too, and those stay hers to fight. */
    private static boolean realPlayer(Object someone) {
        if (!(someone instanceof IsoPlayer) || someone instanceof NpcBody) {
            return false;
        }
        for (IsoPlayer player : IsoPlayer.players) {
            if (player == someone) {
                return true;
            }
        }
        return false;
    }

    /**
     * Called from PlayerOnlyEvents before any Lua event runs its listeners. Events without
     * her: false, the engine runs them as usual. With her: runs the listeners itself, as
     * the engine does, skipping blocked files, and returns true. Never throws.
     */
    public static boolean triggerForHer(zombie.Lua.Event event, se.krka.kahlua.integration.LuaCaller caller,
                                        Object[] params) {
        if (eventGuardBroken || params == null || event == null || event.callbacks.isEmpty()) {
            return false;
        }
        try {
            boolean withHer = false;
            for (int i = 0; i < params.length && !withHer; i++) {
                withHer = params[i] instanceof NpcBody;
            }
            if (!withHer) {
                return false;
            }
            if (eventsSeenWithHer.add(event.name)) {
                StringBuilder files = new StringBuilder();
                for (se.krka.kahlua.vm.LuaClosure c : event.callbacks) {
                    files.append(" | ").append(c.prototype == null ? "?" : protoFile(c.prototype));
                }
                System.out.println("[LLMNPC] event with her: " + event.name + files);
            }
            // Her experience gains are announced to the base game only (2026-12-31: experience display mods
            // showed them as the player's own).
            boolean herXp = "AddXP".equals(event.name) && params.length > 0 && params[0] instanceof NpcBody;
            java.util.List<se.krka.kahlua.vm.LuaClosure> callbacks = event.callbacks;
            for (int n = 0; n < callbacks.size(); n++) {
                se.krka.kahlua.vm.LuaClosure closure = callbacks.get(n);
                String file = closure.prototype == null ? "" : protoFile(closure.prototype).replace('\\', '/');
                if (herXp && !file.endsWith("XpUpdate.lua")) {
                    continue;
                }
                if (blockedListener(file)) {
                    if (eventsSeenWithHer.add(event.name + " " + file)) {
                        System.out.println("[LLMNPC] skipped for her: " + event.name + " in " + file);
                    }
                    continue;
                }
                try {
                    caller.protectedCallVoid(zombie.Lua.LuaManager.thread, closure, params);
                } catch (Exception exc) {
                    zombie.core.logger.ExceptionLogger.logException(exc);
                }
                if (!callbacks.contains(closure)) {
                    n--;                     // a listener that removed itself, as the engine allows
                }
            }
            return true;
        } catch (Throwable exc) {
            eventGuardBroken = true;
            System.out.println("[LLMNPC] event guard disabled: " + exc);
            return false;
        }
    }

    /** The Lua file a function comes from: since game 42.23 Prototype keeps it in origin (it had a file field). */
    private static String protoFile(se.krka.kahlua.vm.Prototype prototype) {
        return prototype.origin == null || prototype.origin.file() == null ? "" : prototype.origin.file();
    }

    private static boolean blockedListener(String file) {
        return BLOCKED_LISTENER_FILES.contains(file.substring(file.lastIndexOf('/') + 1));
    }

    private static java.lang.reflect.Field ballisticsOwner;
    private static boolean ballisticsBroken;

    /**
     * Called from NpcAim after the engine updates any character's ballistics: if it is
     * hers and she is aiming at a zombie, her aiming point becomes that zombie instead of
     * the user's cursor. Runs inside the engine's update, so it must never throw.
     */
    public static void aimBallistics(zombie.core.physics.BallisticsController controller) {
        if (ballisticsBroken) {
            return;
        }
        try {
            if (ballisticsOwner == null) {
                ballisticsOwner = zombie.core.physics.BallisticsController.class.getDeclaredField("isoGameCharacter");
                ballisticsOwner.setAccessible(true);
            }
            if (ballisticsOwner.get(controller) instanceof NpcBody body) {
                // Always her own point: the zombie in her sights, else the one she faces,
                // else straight ahead. Left alone it was the user's cursor (the author saw her aim at nothing).
                IsoMovingObject sights = body.aimTarget != null && !body.aimTarget.isDead() ? body.aimTarget
                    : body.lookTarget instanceof IsoZombie z && !z.isDead() && body.DistTo(z) <= GUN_RANGE_TILES * 2
                        ? z : null;
                float x = sights != null ? sights.getX() : body.getX() + body.getForwardDirection().x * AIM_AHEAD_TILES;
                float y = sights != null ? sights.getY() : body.getY() + body.getForwardDirection().y * AIM_AHEAD_TILES;
                // The engine's reticle lies on the ground plane and is looked at along the camera, which sees a
                // point one floor up three tiles further north-west: for a target on floor z the ground point is
                // moved by that, and the aiming position (which the engine compares with the target's own) gets
                // its floor (BallisticsController.update, CombatManager.isHittableBallisticsTarget).
                // And she aims at the body, not at the ground under its feet: there the camera's line only brushed
                // the feet (from the roof, 4 shots in 9 found no target with every shot set to hit, and the hits
                // did 0.6 of a zombie's health, 2026-12-16). A player's cursor sits on the chest.
                float z = sights != null ? sights.getZ() : body.getZ();
                float up = 3.0f * (z + (sights instanceof IsoZombie lying && lying.isProne() ? AIM_LYING_FLOORS : AIM_CHEST_FLOORS));
                controller.getIsoAimingPosition().set(x, y, z);
                zombie.core.physics.Bullet.updateBallisticsAimReticlePosition(body.getID(), x - up, 0.0f, y - up);
            }
        } catch (Throwable exc) {
            ballisticsBroken = true;   // once, loudly, then out of the way
            System.out.println("[LLMNPC] aim patch disabled: " + exc);
        }
    }

    /** The zombie she is aiming at, for NpcAimValid: it counts as under her sights. Never throws. */
    public static boolean inHerSights(zombie.core.physics.BallisticsController controller, int id) {
        if (ballisticsBroken || ballisticsOwner == null) {
            return false;
        }
        try {
            return ballisticsOwner.get(controller) instanceof NpcBody body && body.aimTarget != null
                && !body.aimTarget.isDead() && body.aimTarget.getID() == id;
        } catch (Throwable exc) {
            return false;
        }
    }

    /**
     * First ranged layer: stand, gun up, face the zombie, let the aim settle, fire, and
     * never with the player near the line of fire.
     */
    private void shoot(IsoZombie target) {
        lastResult = fightResult();
        if (walking && !sidestepping) {
            stopPath(fightResult());
        }
        vars.aiming = aimRaised = true;
        if (target != aimTarget) {
            aimTarget = target;
            aimSettleSeconds = 0;
            lowChanceSeconds = 0;
        }
        lookTarget = target;
        // Exactly at it, not within the ten degrees that is fine for a bat.
        float dx = target.getX() - getX();
        float dy = target.getY() - getY();
        // Where the engine actually left her facing, before this frame's correction: turn
        // animations overshoot by 10-15 degrees and recoil kicks her up to 30 off, and both
        // win over the facing set here for a second or two (measured). Shooting on a timer
        // alone fired into that (aiming at nothing after turning back).
        double offTarget = Math.abs(Math.IEEEremainder(getDirectionAngle() - Math.toDegrees(Math.atan2(dy, dx)), 360.0));
        if (dx != 0.0f || dy != 0.0f) {
            setForwardDirection(dx, dy);
            facingAsked = getDirectionAngle();
        }
        boolean busy = isAttackStarted() || isPerformingAttackAnimation() || isCurrentState(SwipeStatePlayer.instance());
        // The aim steadies on a bearing: recoil, or the target swinging well off it, starts
        // it again. One walking straight at her stays on its bearing and gets shot.
        double bearing = Math.atan2(dy, dx);
        double drift = Math.abs(Math.atan2(Math.sin(bearing - aimBearing), Math.cos(bearing - aimBearing)));
        // Not the engine's recoil delay: for her it sometimes never ran down (she held fire a
        // whole scene). The engine checks it only for mouse-driven shots; her own one-second
        // aim already spaces her shots.
        if (busy) {
            holdReason = "busy:" + actionStates();
            aimSettleSeconds = 0;
            aimBearing = bearing;
            return;
        }
        if (drift > AIM_DRIFT_RADIANS) {
            // It moved across her sights: the aim follows it, losing half of what it had,
            // rather than starting over (a sideways walker was never shot at).
            aimSettleSeconds = Math.min(aimSettleSeconds, GUN_SETTLE_SECONDS / 2);
            aimBearing = bearing;
        }
        // The aim steadies only while she is really on it. If the engine never quite lets her
        // line up, a wider margin is accepted after a while rather than never firing.
        // Close up a zombie fills a wider angle, and a full second of aim let one walk from
        // nearly 5 tiles to under 2 for a single shot: margin and settle time scale with range.
        float gap = (float) Math.hypot(dx, dy);
        double alignDegrees = Math.max(GUN_ALIGN_DEGREES, Math.toDegrees(Math.atan2(GUN_TARGET_HALF_WIDTH, gap)));
        float settle = GUN_SETTLE_SECONDS * Math.max(GUN_QUICK_SETTLE_FRACTION,
            Math.min(1.0f, (gap - GUN_QUICK_TILES) / (GUN_SETTLE_FULL_TILES - GUN_QUICK_TILES)));
        alignSeconds = offTarget <= alignDegrees ? 0 : alignSeconds + frameSeconds();
        if (offTarget > (alignSeconds < GUN_ALIGN_PATIENCE_SECONDS ? alignDegrees : GUN_ALIGN_LOOSE_DEGREES)) {
            holdReason = String.format(java.util.Locale.ROOT, "aligning:%.0f", offTarget);
            return;
        }
        aimSettleSeconds += frameSeconds();
        IsoMovingObject inLine = inLineOfFire(target, aimSettleSeconds >= settle);
        boolean clear = inLine == null;
        blockedSeconds = clear ? 0 : blockedSeconds + frameSeconds();
        if (!clear && blockedSeconds >= LOF_SIDESTEP_SECONDS && !walking) {
            sidestepFrom(target, inLine);    // someone is in the way: move for a clear shot
        }
        if (aimSettleSeconds < settle || !clear) {
            holdReason = aimSettleSeconds < settle ? "settling" : "lineOfFire";
            return;
        }
        // A poor shot waits (2026-12-17): just after she raised the gun or stopped walking the game gives her
        // 5 to 25 in 100, and a few seconds later 50 to 70 at the same zombie. She holds while the game's own chance
        // is under LOW_CHANCE, for LOW_CHANCE_MOST_SECONDS at most (a far one may never be better: then she shoots),
        // and never with one close.
        // (2026-12-22, measured right after a walk: three first shots out of three went off at exactly 30, the moment
        // the hold let go, and the next ones at the same zombie had 53 to 59. So while the chance is still climbing
        // and under STEADY_CHANCE she keeps aiming too, inside the same few seconds.)
        float chance = hitChance(target);
        if ((chanceSampleIn -= frameSeconds()) <= 0) {
            chanceRising = chance > chanceSample + 1.0f;
            chanceSample = chance;
            chanceSampleIn = 0.25f;
        }
        if (chance >= 0 && (chance < LOW_CHANCE || (chance < STEADY_CHANCE && chanceRising)) && gap > LOW_CHANCE_CLOSE_TILES
                && (lowChanceSeconds += frameSeconds()) < LOW_CHANCE_MOST_SECONDS) {
            holdReason = String.format(java.util.Locale.ROOT, "steadying:%.0f", chance);
            return;
        }
        float waited = lowChanceSeconds;
        lowChanceSeconds = 0;
        holdReason = "fired";
        aimSettleSeconds = 0;   // every shot is aimed afresh (she fired too fast)
        setDoShove(false);
        AttemptAttack(0.0f);
        vars.initiateAttack = isInitiateAttack();
        if (isAttackStarted()) {
            shotsFired++;
            shotChance = chance;
            shotWaited = waited;
            swingTarget = target;
            swingTargetHealth = target.getHealth();
            swingTargetX = target.getX();
            swingTargetY = target.getY();
            swingWasShove = false;
            HandWeapon gun = gunInHands();
            float dist = DistTo(target);
            // lastHit: how many the shot before this one could land on (the engine's count), -1 when it never got that far.
            int lastHit = getLastHitCount();
            setLastHitCount(-1);
            System.out.println(String.format(java.util.Locale.ROOT,
                "[LLMNPC] shot: off=%.0f dist=%.1f floors=%.1f lastHit=%d aimDelay=%.1f movingFor=%.1f base=%d aimingMod=%.1f sight=%.1f-%.1f "
                    + "movePenalty=%.1f health=%.2f dmg=%.2f-%.2f missSetting=%d chance=%.0f target=%.1f,%.1f lastOn=%s",
                offTarget, dist, getZ() - target.getZ(), lastHit, getAimingDelay(), getBeenMovingFor(), gun == null ? -1 : gun.getHitChance(),
                gun == null ? 0f : gun.getAimingPerkHitChanceModifier(),
                gun == null ? 0f : gun.getMinSightRange(this), gun == null ? 0f : gun.getMaxSightRange(this),
                zombie.CombatManager.getMovePenalty(this, dist), target.getHealth(),
                gun == null ? 0f : gun.getMinDamage(), gun == null ? 0f : gun.getMaxDamage(),
                zombie.SandboxOptions.instance.firearmUseDamageChance.getValue(), hitChance(target),
                target.getX(), target.getY(), lastShotOn()));
        }
    }

    private static final float LOW_CHANCE = 30.0f;
    private static final float STEADY_CHANCE = 50.0f;
    private float chanceSample = -1, chanceSampleIn;
    private boolean chanceRising;
    private static final float LOW_CHANCE_CLOSE_TILES = 6.0f;
    private static final float LOW_CHANCE_MOST_SECONDS = 3.0f;
    private float lowChanceSeconds;
    private float shotChance = -1;       // the game's chance for the shot in the air, taken just before it
    private float shotWaited;

    /**
     * The player stands in her line of fire: she strafes a step sideways, away from the
     * player's side, still aiming, rather than holding fire while it walks in (seen in a
     * test: 4 s without a shot from 5 tiles to 2).
     */
    private void sidestepFrom(IsoZombie target, IsoMovingObject inLine) {
        float tx = target.getX() - getX();
        float ty = target.getY() - getY();
        float len = (float) Math.sqrt(tx * tx + ty * ty);
        if (len < 0.01f || inLine == null) {
            return;
        }
        float sx = -ty / len;
        float sy = tx / len;
        float px = inLine.getX() - getX();
        float py = inLine.getY() - getY();
        if (px * sx + py * sy > 0) {         // that side is theirs: go the other way
            sx = -sx;
            sy = -sy;
        }
        if (!clearSteps(sx, sy, 1)) {
            sx = -sx;
            sy = -sy;
            if (!clearSteps(sx, sy, 1)) {
                return;                      // no room either side: she waits
            }
        }
        sidestepping = true;
        System.out.println("[LLMNPC] sidestep: " + (inLine instanceof IsoPlayer ? "the player" : "another mod's companion")
            + " was in her line of fire");
        blockedSeconds = 0;
        startPath();
        lastResult = fightResult();
        getPathFindBehavior2().pathToLocationF(getX() + sx * SIDESTEP_TILES, getY() + sy * SIDESTEP_TILES, getZ());
    }

    /**
     * Who stands in her line of fire, null when it is clear: the player near her line to the target, or another
     * mod's companion the game would give the shot to. Those walk in a zombie's body, and the game gives a bullet
     * to the nearest body its gun rules can land on, well off her line when it is close: with one standing two
     * tiles beside her she emptied a magazine at a zombie 12 tiles off and every round went into the companion
     * (2026-12-17, the game's own hit list). The game is asked only as she is about to fire, and only with such
     * a companion around. She holds and steps aside for them as she does for the player.
     */
    private IsoMovingObject inLineOfFire(IsoZombie target, boolean aboutToFire) {
        // The player, whether she follows him or not: on a walk order or a watch she follows no one, and shot at one
        // with him standing on its square (2026-12-17).
        IsoMovingObject him = followTarget != null ? followTarget : IsoPlayer.players[0];
        if (him != null && him != this && onLineTo(target, him, 1.2f)) {
            return him;
        }
        if (!aboutToFire || companions.isEmpty()) {
            return null;
        }
        IsoMovingObject first = shotWouldLandOn();
        return first != null && first != target && companions.contains(first) ? first : null;
    }

    /** What the game would give her shot to as she stands and aims now (the first of its own list), or null. */
    private IsoMovingObject shotWouldLandOn() {
        try {
            zombie.CombatManager combat = zombie.CombatManager.getInstance();
            combat.calculateAttackVars(this);
            combat.calculateHitInfoList(this);
            ArrayList<zombie.network.fields.hit.HitInfo> hits = getHitInfoList();
            return hits.isEmpty() ? null : hits.get(0).getObject();
        } catch (RuntimeException exc) {
            return null;
        }
    }

    /** Within GUN_CLEAR_TILES of her line to the target, from her to it and as far past it as given (1 is at it). */
    private boolean onLineTo(IsoZombie target, IsoMovingObject other, float past) {
        float tx = target.getX() - getX();
        float ty = target.getY() - getY();
        float px = other.getX() - getX();
        float py = other.getY() - getY();
        float len2 = tx * tx + ty * ty;
        if (len2 < 0.01f) {
            return false;
        }
        float along = (px * tx + py * ty) / len2;    // 0 at her, 1 at the target
        if (along < 0) {
            return false;                             // behind her
        }
        // Shooting down from above, the shot passes over their head until it is nearly at the target.
        if (getZ() + (target.getZ() - getZ()) * Math.min(along, 1.0f) - other.getZ() > 0.8f) {
            return false;
        }
        float cx = tx * Math.min(along, past);
        float cy = ty * Math.min(along, past);
        return Math.hypot(px - cx, py - cy) <= GUN_CLEAR_TILES;
    }

    /** Other mods' companions around her (updateLOS): people to her, zombies to the game's guns. */
    private final ArrayList<IsoZombie> companions = new ArrayList<>();

    private float health() {
        return getBodyDamage().getOverallBodyHealth();
    }

    private int zombiesWithin(float range) {
        int count = 0;
        for (IsoMovingObject seen : spottedList) {
            // Her floor only: a crowd on the floor below an upstairs room is not on her (height).
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && zombie.isStanding() && sameFloor(zombie)
                    && DistTo(zombie) <= range && !behindWalls(zombie)) {
                count++;
            }
        }
        return count;
    }

    /**
     * On her floor or on the stairs to it. On stairs a zombie's height is between floors,
     * and an exact match left one coming down the stairs invisible to her until it bit.
     */
    private boolean sameFloor(IsoMovingObject other) {
        return Math.abs(other.getZ() - getZ()) < SAME_FLOOR_GAP;
    }

    /** Zombies she can see that are after her or the player she is with. */
    private int zombiesHunting() {
        int count = 0;
        for (IsoMovingObject seen : spottedList) {
            // Her floor only: upstairs with a crowd hunting her below, she holds the stairs;
            // fleeing would take her down them into it.
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && sameFloor(zombie) && !behindWalls(zombie)) {
                IsoMovingObject target = zombie.getTarget();
                if (target == this || (target != null && target == followTarget)) {
                    count++;
                }
            }
        }
        return count;
    }

    /** She can no longer win this: outnumbered, too hurt, or dying with no room to bandage. */
    private boolean inDanger() {
        // Cornered is not a reason to flee: there is nowhere to run, and trying got her killed
        // in a closed room without a swing (indoor test). She fights.
        // Any reason to run needs somewhere to run to: with zombies on her in a closed room,
        // running only turns her back on them (indoor tests).
        boolean reason = stance == 2
            || (health() < LOW_HEALTH && nearestZombie(LOW_HEALTH_DANGER_TILES) != null)
            || (isUrgent() && findBandage() != null && nearestZombie(BANDAGE_SAFE_TILES) != null);
        return reason && wayOut();
    }

    /** Somewhere to run that does not go through the zombies close to her. */
    private boolean wayOut() {
        return nearestZombie(ESCAPE_DANGER_TILES) == null || !Double.isNaN(escapeHeading());
    }

    /** Feeling safe, and how fast she is really losing health, measured rather than assumed. */
    private static final float DOOR_HEAR_TILES = 15.0f;
    private float doorsIn;

    /** Answers the brain's door_open checks (NativeBody.doorsAsked), a few times a second, on the game's thread. */
    private void watchDoors() {
        var asked = llmnpc.brain.NativeBody.doorsAsked;
        var states = llmnpc.brain.NativeBody.doorStates;
        if (asked.isEmpty()) {
            if (!states.isEmpty()) states.clear();
            return;
        }
        if ((doorsIn -= frameSeconds()) > 0) return;
        doorsIn = 0.25f;
        long now = System.currentTimeMillis();
        for (var it = asked.entrySet().iterator(); it.hasNext();) {
            var entry = it.next();
            Boolean open = null;
            if (now - entry.getValue() > 5000) {
                it.remove();                          // no mission waits on it any more
            } else {
                try {
                    String[] at = entry.getKey().split(",");
                    open = doorOpenAt(Integer.parseInt(at[0]), Integer.parseInt(at[1]), Integer.parseInt(at[2]));
                } catch (RuntimeException exc) {
                    open = null;
                }
            }
            if (open == null) states.remove(entry.getKey()); else states.put(entry.getKey(), open);
        }
    }

    /**
     * Whether the door or gate on that square is open, as far as she can tell from where she is: one she has a
     * line to, or one near enough to hear it open (on a roof, the door in the wall below her is out of her
     * sight). Null when she cannot tell. A door that is gone (broken down) is an open way.
     */
    private Boolean doorOpenAt(int x, int y, int z) {
        IsoGridSquare square = getCell().getGridSquare(x, y, z);
        IsoGridSquare mine = getCurrentSquare();
        if (square == null || mine == null) return null;
        boolean near = Math.hypot(x + 0.5 - getX(), y + 0.5 - getY()) <= DOOR_HEAR_TILES && Math.abs(z - getZ()) <= 3.0f;
        if (!near && LosUtil.lineClear(getCell(), mine.getX(), mine.getY(), mine.getZ(), x, y, z, false)
                == LosUtil.TestResults.Blocked) {
            return null;
        }
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            IsoObject object = objects.get(i);
            if (object instanceof zombie.iso.objects.IsoDoor door) return door.IsOpen();
            if (object instanceof zombie.iso.objects.IsoThumpable built && built.isDoor()) return built.IsOpen();
        }
        return true;
    }

    private void updateSenses() {
        watchDoors();
        boolean zombieInView = false;
        for (IsoMovingObject seen : spottedList) {
            zombieInView |= seen instanceof IsoZombie zombie && !zombie.isDead();
        }
        calmSeconds = zombieInView ? 0 : calmSeconds + frameSeconds();
        updateStance();
        if ((sampleIn -= frameSeconds()) <= 0) {
            sampleIn = DRAIN_SAMPLE_SECONDS;
            float lost = healthSample < 0 ? 0 : Math.max(0, healthSample - health());
            drainPerSecond = (drainPerSecond + lost / DRAIN_SAMPLE_SECONDS) / 2;
            healthSample = health();
        }
    }

    /**
     * How she reads the crowd: few, a fight she should keep at arm's length, or too
     * many. Thresholds differ going up and down, and each stance holds a few seconds,
     * so a count wavering at the edge does not flip her back and forth.
     */
    private void updateStance() {
        // Only zombies coming for her or the player count (2026-11-03): a city street
        // full of wanderers is not a reason to run and drag the player away.
        int crowd = zombiesHunting();
        stanceSeconds += frameSeconds();
        int wanted = crowd > FLEE_ENTER || (stance == 2 && crowd > FLEE_LEAVE) ? 2 : 0;
        boolean rising = wanted > stance;
        if (wanted != stance && (rising || crowd == 0 || stanceSeconds >= STANCE_HOLD_SECONDS)) {
            stance = wanted;
            stanceSeconds = 0;
            if (stance == 0) {
                cornered = false;
                retreatBlocked = Double.NaN;
            }
        }
    }

    private int zombiesInView() {
        int count = 0;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead()) {
                count++;
            }
        }
        return count;
    }

    /** She is running to break contact; once started, the run is finished before she fights again. */
    private boolean retreating() {
        return breakingContact;
    }

    /**
     * When backing off is not enough: two standing zombies inside striking range, or one
     * that has stayed on her for a while however she backs. Walking backwards she cannot
     * outpace them, so she turns and really runs.
     */
    /**
     * She has run twice in a short while from the same spot and one is on her there again: running is
     * not working (it waits at the top of the stairs she is sent up), so she stands
     * and fights it. On stairs she ran, came back up the stairs
     * on her order, ran again, four times over (height test).
     */
    private boolean ranFromTooOften(IsoZombie zombie) {
        return zombie != null && runsFromIt >= RUNS_BEFORE_STAND && sinceRun < RUN_AGAIN_SECONDS
            && Math.hypot(getX() - runFromX, getY() - runFromY) <= RUN_SAME_PLACE_TILES;
    }

    private boolean shouldBreakContact() {
        if (!inFight() || cornered || boxedSeconds > 0 || ranFromTooOften(nearestStanding(KITE_PRESSURE_TILES))
                || (zombiesWithin(KITE_PRESSURE_TILES) < BREAK_ZOMBIES && caughtSeconds < CAUGHT_SECONDS)) {
            return false;
        }
        if (Double.isNaN(escapeHeading())) {
            // No way out that does not go through them, a room's walls say: she stands and
            // fights. Running into them got her held and killed (indoor test).
            boxedSeconds = BOXED_SECONDS;
            caughtSeconds = 0;
            return false;
        }
        return true;
    }

    /**
     * The open way to run, or NaN when there is none: the first two tiles must be clear
     * and must not lead towards a zombie close by, and the far end must be open ground.
     */
    private double escapeHeading() {
        double best = Double.MAX_VALUE;
        double heading = Double.NaN;
        for (int i = 0; i < 8; i++) {
            double angle = i * Math.PI / 4;
            if (!Double.isNaN(retreatBlocked) && Math.abs(angle - retreatBlocked) < 0.1) {
                continue;
            }
            float dx = (float) Math.cos(angle);
            float dy = (float) Math.sin(angle);
            if (!clearSteps(dx, dy, ESCAPE_CLEAR_TILES) || towardsZombie(dx, dy)) {
                continue;
            }
            IsoGridSquare end = getCell().getGridSquare((int) (getX() + dx * BREAK_RUN_TILES),
                (int) (getY() + dy * BREAK_RUN_TILES), (int) getZ());
            if (end == null || !end.isFree(false)) {
                continue;
            }
            double pressure = 0;
            float x = getX() + dx * BREAK_RUN_TILES;
            float y = getY() + dy * BREAK_RUN_TILES;
            for (IsoMovingObject seen : spottedList) {
                if (seen instanceof IsoZombie zombie && !zombie.isDead() && sameFloor(zombie) && DistTo(zombie) <= CROWD_TILES) {
                    double gap = Math.max(0.5, Math.hypot(zombie.getX() - x, zombie.getY() - y));
                    pressure += 1.0 / (gap * gap);
                }
            }
            if (pressure < best) {
                best = pressure;
                heading = angle;
            }
        }
        return heading;
    }

    /** Each tile along the way, out to this far, is open and not walled off from the one before. */
    private boolean clearSteps(float dx, float dy, int tiles) {
        IsoGridSquare from = getCurrentSquare();
        for (int step = 1; step <= tiles && from != null; step++) {
            IsoGridSquare next = getCell().getGridSquare((int) (getX() + dx * step), (int) (getY() + dy * step),
                (int) getZ());
            if (next == null || !next.isFree(false) || (next != from && from.isBlockedTo(next))) {
                return false;
            }
            from = next;
        }
        return from != null;
    }

    /** Running this way would take her at or past a zombie that is already close. */
    private boolean towardsZombie(float dx, float dy) {
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && DistTo(zombie) <= ESCAPE_DANGER_TILES) {
                float zx = zombie.getX() - getX();
                float zy = zombie.getY() - getY();
                float len = (float) Math.sqrt(zx * zx + zy * zy);
                if (len > 0.01f && (zx * dx + zy * dy) / len > ESCAPE_MAX_COS) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Breaking contact is a clean run, nothing else: bat down, facing where she goes, at
     * a run, far enough to turn and fight again. It ends when she gets there.
     */
    private void steerRetreat() {
        if (!breakingContact) {
            if (walking) {
                stopPath(fightResult());   // drops any walking-backwards path and its raised bat
            }
            breakingContact = true;
            breakSeconds = 0;
            caughtSeconds = 0;
            brokeFrom = nearestStanding(ENGAGE_TILES);
            brokeFromUnseen = 0;
            // Counted by place, not by zombie: on the stairs the one she ran from was out of
            // her sight at times, so she could not tell it was the same one.
            boolean samePlace = Math.hypot(getX() - runFromX, getY() - runFromY) <= RUN_SAME_PLACE_TILES;
            runsFromIt = samePlace && sinceRun < RUN_AGAIN_SECONDS ? runsFromIt + 1 : 1;
            runFromX = getX();
            runFromY = getY();
            sinceRun = 0;
            backOff();
            return;
        }
        breakSeconds += frameSeconds();
        boolean ending = breakSeconds >= (gunInHands() != null ? GUN_BREAK_MAX_SECONDS : BREAK_MAX_SECONDS)
            || (getPath2() != null && remainingPathTiles() < BREAK_TURN_TILES);
        if (!walking || ending) {
            breakingContact = false;       // far enough: turn and fight
            lastResult = fightResult();
            IsoZombie threat = nearestStanding(ENGAGE_TILES * 2);
            if (threat == null) {
                threat = rememberedThreat(gunInHands() != null ? GUN_HOLD_TILES : ENGAGE_TILES * 2);
            }
            if (walking && threat != null) {
                // Raise the bat while still moving, as a player does: the engine goes from
                // the run straight into walking backwards, turning as she slows, instead of
                // pulling up to a full stop first.
                backing = true;
                backCheckX = getX();
                backCheckY = getY();
                backCheckSeconds = 0;
                vars.aiming = true;
                face(threat);
            } else if (walking) {
                stopPath(fightResult());
            }
        }
    }

    /** Runs towards the open side: of eight headings, the clear one with the least pressure. */
    private void backOff() {
        double heading = escapeHeading();
        if (Double.isNaN(heading)) {
            boxedSeconds = BOXED_SECONDS;   // no way out: she fights where she stands
            breakingContact = false;
            return;
        }
        retreatHeading = heading;
        startPath();
        lastResult = "retreating";
        vars.running = true;   // backing off at a walk, the crowd keeps pace
        // With a gun she needs real room: a 6-tile run had them on her again after a shot or
        // two, so twice that, as far along this heading as the ground allows.
        float runTiles = BREAK_RUN_TILES;
        if (gunInHands() != null) {
            for (float tiles : new float[] {GUN_BREAK_RUN_TILES, GUN_BREAK_RUN_TILES * 0.75f}) {
                IsoGridSquare end = getCell().getGridSquare((int) (getX() + Math.cos(heading) * tiles),
                    (int) (getY() + Math.sin(heading) * tiles), (int) getZ());
                if (end != null && end.isFree(false)) {
                    runTiles = tiles;
                    break;
                }
            }
        }
        getPathFindBehavior2().pathToLocationF(getX() + (float) (Math.cos(heading) * runTiles),
            getY() + (float) (Math.sin(heading) * runTiles), getZ());
    }

    private boolean feelsSafe() {
        return calmSeconds >= SAFE_AFTER_SECONDS;
    }

    /** A wound that will kill her soon if she leaves it. */
    private boolean isUrgent() {
        return isSerious(worstWound(this))
            && (health() < LOW_HEALTH || (drainPerSecond > 0 && health() / drainPerSecond < URGENT_SECONDS_TO_LIVE));
    }

    /**
     * Her survival rules, in order: run if it is hopeless, fight what is on her,
     * then bandage herself once it is quiet. Whatever she was doing pauses and
     * resumes afterwards. These run without the brain, which hears about them later.
     */
    private void watchReflexes() {
        if (shutIn) return;   // shut in at the start: she does not fight the herd through the windows
        boolean held = orderHoldSeconds > 0;
        boolean moving = walkOrder || (followTarget != null && !playerLeaving());
        if (held && !critical()) {
            watchReflexesUnderOrders(moving);
        } else if (followTarget != null && playerLeaving() && !critical()) {
            watchReflexesUnderOrders(true);   // the player is getting away: go with them
        } else {
            watchAllReflexes();
        }
    }

    /** Only what puts her life at stake overrides the player. */
    /** Insisting widens what the player can ask of her, but never into a crowd or near death. */
    private boolean critical() {
        return stance == 2
            || zombiesWithin(KITE_PRESSURE_TILES) >= SURROUNDED_ZOMBIES
            || (health() < CRITICAL_HEALTH && nearestZombie(CRITICAL_ZOMBIE_TILES) != null)
            || zombiesWithin(PINNED_TILES) >= SURROUNDED_ZOMBIES
            || (isUrgent() && findBandage() != null && nearestZombie(CRITICAL_ZOMBIE_TILES) != null);
    }

    private boolean playerLeaving() {
        return (followTarget.isRunning() || followTarget.isSprinting()) && DistTo(followTarget) > PLAYER_LEAVING_TILES;
    }

    /** On the move she only clears what is in her way; standing still she still defends herself. */
    private void watchReflexesUnderOrders(boolean moving) {
        if (fleeing || inFight()) {
            return;
        }
        float reflexReach = moving ? BLOCKING_TILES : DEFEND_TRIGGER_TILES;
        if (nearestZombie(reflexReach) != null) {
            resumeResult = lastResult;
            defending = true;
            failures = 0;
            retryIn = 0;
            stopPath("defending");
        }
    }

    private void watchAllReflexes() {
        if (!treating && defending && urgentAndRoomToBandage()) {
            defending = false;   // bleeding out beats keeping a distant crowd at bay
            resumeOrder();
        }
        if (!fleeing && inDanger()) {
            fighting = false;
            defending = false;
            bandagingReflex = false;
            resumeResult = treating ? "treating" : lastResult;
            startFlee(false);
        } else if (!fleeing && !inFight() && !treating && urgentAndRoomToBandage()) {
            resumeResult = lastResult;
            bandagingReflex = true;
            patient = this;
            treatSeconds = BANDAGE_SECONDS;
            treating = true;
            stopPath("bandaging");
        } else if (!fleeing && !inFight() && shouldEngage()) {
            // A downed one she can see nearby is finished, not left to get up.
            // With a loaded gun she takes on one in sight within her gun's range, not only
            // within a bat's 4 tiles: she kept following with one in plain view.
            resumeResult = lastResult;
            defending = true;
            failures = 0;
            retryIn = 0;
            stopPath("defending");
        } else if (!fleeing && !inFight() && !treating && orderHoldSeconds <= 0 && needsBandaging()) {
            resumeResult = lastResult;
            bandagingReflex = true;
            patient = this;
            treatSeconds = BANDAGE_SECONDS;
            treating = true;
            stopPath("bandaging");
        }
    }

    private boolean urgentAndRoomToBandage() {
        return isUrgent() && findBandage() != null && nearestZombie(BANDAGE_SAFE_TILES) == null;
    }

    /** Anything can wait until she feels safe, except a wound that is killing her. */
    private boolean needsBandaging() {
        return worstWound(this) != null && findBandage() != null
            && (feelsSafe() || (isUrgent() && nearestZombie(BANDAGE_SAFE_TILES) == null));
    }

    /** Scratches can wait: the reflex must not spend her bandages on them. */
    private boolean isSerious(BodyPart wound) {
        return wound != null && (wound.bleeding() || wound.bitten() || wound.isCut() || wound.deepWounded());
    }

    private BodyPart worstWound(IsoGameCharacter who) {
        BodyPart worst = null;
        float level = 0;
        ArrayList<BodyPart> parts = who.getBodyDamage().getBodyParts();
        for (BodyPart part : parts) {
            if (part.getBandageNeededDamageLevel() > level) {
                worst = part;
                level = part.getBandageNeededDamageLevel();
            }
        }
        return worst;
    }

    /** Best first: what the game lets one bandage with. Only "Bandage" and "RippedSheets" counted, and with a
     *  sterilized bandage in her things she said she was out (2026-11-26). Dirty ones last. */
    private static final String[] BANDAGES = {"AlcoholBandage", "Bandage", "AlcoholRippedSheets", "RippedSheets",
        "AlcoholDenimStrips", "DenimStrips", "Bandaid"};

    private InventoryItem findBandage() {
        List<InventoryItem> all = bandagesCarried();
        for (String type : BANDAGES) {
            for (InventoryItem item : all) if (type.equals(item.getType())) return item;
        }
        return all.isEmpty() ? null : all.get(0);
    }

    /** Everything she carries that she can bandage with, in her bags too. */
    private List<InventoryItem> bandagesCarried() {
        List<InventoryItem> out = new ArrayList<>();
        java.util.ArrayDeque<zombie.inventory.ItemContainer> boxes = new java.util.ArrayDeque<>();
        boxes.add(getInventory());
        while (!boxes.isEmpty()) {
            var items = boxes.poll().getItems();
            for (int i = 0; i < items.size(); i++) {
                InventoryItem item = items.get(i);
                if (item instanceof zombie.inventory.types.InventoryContainer bag) boxes.add(bag.getInventory());
                else if (item.isCanBandage()) out.add(item);
            }
        }
        return out;
    }

    private void steerTreat() {
        if (patient != this && (patient.isDead() || DistTo(patient) > TREAT_REACH_TILES)) {
            if (patient.isDead()) {
                endTreat("treated");
            } else if (!walking || (repathIn -= frameSeconds()) <= 0) {
                repathIn = FOLLOW_REPATH_SECONDS;
                startPath();
                lastResult = "treating";
                getPathFindBehavior2().pathToCharacter(patient);
            }
            return;
        }
        if (walking) {
            stopPath("treating");
        }
        if (!safeToBandage()) {
            stopTreatAnimation();   // wait for room, and let her reflexes deal with what is close
            return;
        }
        BodyPart wound = worstWound(patient);
        InventoryItem bandage = findBandage();
        if (wound == null || (bandagingReflex && !feelsSafe() && !isUrgent())) {
            // Nothing bandaged at all: say so ("wounds bandaged" for a cut that had closed by itself, 2026-11-26).
            endTreat(wound == null && bandagedNow == 0 && !bandagingReflex ? "nothing_to_treat" : "treated");
        } else if (bandage == null) {
            endTreat("no_bandage");
        } else if (!treatAnimating) {
            startTreatAnimation(wound);
        } else if ((treatSeconds -= frameSeconds()) <= 0) {
            stopTreatAnimation();
            float life = BASE_BANDAGE_LIFE + bandage.getBandagePower();
            patient.getBodyDamage().SetBandaged(wound.getIndex(), true, life, bandage.isAlcoholic(),
                bandage.getModule() + "." + bandage.getType());
            bandagedNow++;
            // From the bag it was in: the main inventory's Remove missed bag items.
            if (bandage.getContainer() != null) bandage.getContainer().Remove(bandage);
            else getInventory().Remove(bandage);
        }
    }

    /** The same animation variables the game sets for a player bandaging. */
    private void startTreatAnimation(BodyPart wound) {
        treatAnimating = true;
        treatSeconds = BANDAGE_SECONDS;
        setHideWeaponModel(true);
        if (patient == this) {
            setVariable("PerformingAction", "Bandage");
            setVariable("BandageType", bandagePose(wound));
            setVariable("IsPerformingAnAction", true);
            reportEvent("EventBandage");
        } else {
            faceThisObject(patient);
            setVariable("PerformingAction", "Loot");
            setVariable("LootPosition", "Mid");
            setVariable("IsPerformingAnAction", true);
            reportEvent("EventLootItem");
        }
        stopBandageSound();
        bandageSound = playSound("FirstAidApplyBandage");   // a loop: it must be stopped, as vanilla does
    }

    private void stopBandageSound() {
        if (bandageSound != 0) {
            stopOrTriggerSound(bandageSound);
            bandageSound = 0;
        }
    }

    private void stopTreatAnimation() {
        stopBandageSound();
        if (treatAnimating) {
            treatAnimating = false;
            setHideWeaponModel(false);
            clearVariable("PerformingAction");
            clearVariable("BandageType");
            clearVariable("LootPosition");
            setVariable("IsPerformingAnAction", false);
        }
    }

    private static String bandagePose(BodyPart wound) {
        String part = wound.getType().toString();
        boolean left = part.endsWith("_L");
        if (part.equals("Head") || part.equals("Neck")) {
            return "Head";
        } else if (part.equals("Torso_Lower") || part.equals("Groin")) {
            return "LowerBody";
        } else if (part.equals("Torso_Upper")) {
            return "UpperBody";
        } else if (part.startsWith("Hand") || part.contains("Arm")) {
            return left ? "LeftArm" : "RightArm";
        }
        return left ? "LeftLeg" : "RightLeg";
    }

    private void steerLoot() {
        // A zombie standing within her usual fight range ends the search: her fighting takes over and
        // the brain hears she stopped (force it out, but only within her default fight range).
        if (nearestStanding(loadedGun() != null ? shootRange() : ENGAGE_TILES) != null) {
            lootStep("zombie in range: stopping to fight");
            endLoot("loot_interrupted", "", true);
            resumeResult = "loot_interrupted";
            defending = true;
            failures = 0;
            retryIn = 0;
            stopPath("defending");
            return;
        }
        if (lootKey.startsWith("v")) {
            steerVehicleLoot();
            return;
        }
        if (sweeping && sweepBox == null) {
            sweepBox = nextSweepBox();
            lootSpot = null;
            lootSpotsTried.clear();
            failures = 0;
            retryIn = 0;
            if (sweepBox == null) {
                lootStep("building: nothing left to search");
                endSweep();
                return;
            }
            sweepVisited.add(sweepBox);
            lootStep("building: next " + sweepBox.getContainerByIndex(0).getType() + " at "
                + sweepBox.getSquare().getX() + "," + sweepBox.getSquare().getY());
            lootReport = "searched=" + sweepSearched + ",at=" + sweepBox.getContainerByIndex(0).getType();
        }
        IsoObject box = sweeping ? sweepBox
            : lootKey.startsWith("c") || lootKey.startsWith("o") ? NpcHands.findContainer(getCell(), lootKey)
            : lootKey.startsWith("k") ? findBody() : null;
        List<IsoWorldInventoryObject> ground = lootKey.startsWith("i") ? NpcHands.findGround(getCell(), lootKey) : List.of();
        IsoGridSquare there = box != null ? box.getSquare() : !ground.isEmpty() ? ground.get(0).getSquare() : null;
        if (sweeping && (there == null || box.getContainerCount() == 0)) {
            sweepBox = null;    // gone since she chose it: the next one
            return;
        }
        if (there == null) {
            lootStep("gone");
            endLoot(lootTaken.isEmpty() ? "loot_gone" : "loot_done");
            return;
        }
        if (!sweeping && box != null && lootTaken.isEmpty() && !lootAnimating && searchedAlready(box)) {
            List<InventoryItem> inside = NpcHands.allContents(box);
            lootStep("searched already");
            endLoot(inside.isEmpty() ? "loot_empty" : "loot_nothing", NpcHands.summary(inside, LOOT_LIST_MOST));
            return;
        }
        if (!inLootReach(there)) {
            stopLootAnimation();
            if (walking || retryIn > 0) {
                lootStep(walking ? "walking to " + (lootSpot == null ? "?" : lootSpot.getX() + "," + lootSpot.getY()) : "waiting to retry");
                return;
            }
            lootStep("choosing a spot");
            // Not walking: just arrived out of reach, or the way failed. The next spot beside it.
            lootSpot = nextLootSpot(there);
            if (lootSpot == null && sweeping) {
                sweepUnreachable++;
                sweepBox = null;
                // Outside the building and no way to its two nearest containers: it is shut to
                // her (locked doors; she opens none yet), so the rest are no better. One alone
                // could be a container boxed in by furniture.
                IsoGridSquare mine = getCurrentSquare();
                boolean outside = mine == null || mine.getBuildingDef() == null
                    || mine.getBuildingDef().getID() != sweepBuilding;
                if (sweepSearched == 0 && sweepUnreachable >= (outside ? 2 : SWEEP_MOST_UNREACHABLE)) {
                    endSweep();
                }
                return;
            }
            if (lootSpot == null) {
                endLoot("loot_unreachable");
                return;
            }
            goalX = lootSpot.getX() + 0.5f;
            goalY = lootSpot.getY() + 0.5f;
            goalZ = lootSpot.getZ();
            failures = 0;
            requestWalk();
            return;
        }
        if (walking) {
            stopPath("looting");
        }
        if (nearestZombie(BANDAGE_SAFE_TILES) != null) {
            lootStep("zombie close, waiting");
            stopLootAnimation();    // her reflexes deal with it; she goes on once there is room
            return;
        }
        lootStep(lootAnimating ? "taking" : "opening");
        if (!lootAnimating) {
            if (box != null) {
                IsoPlayer player = IsoPlayer.players[0];   // getInstance() is whoever is updating: her, in her own update
                NpcHands.openAll(box, player != null ? player : this);
            }
            startLootAnimation(box, there);
            lootSeconds = LOOT_OPEN_SECONDS;
            return;
        }
        if ((lootSeconds -= frameSeconds()) > 0) {
            return;
        }
        boolean[] noRoom = {false};
        if (box != null) {
            InventoryItem next = lootTaken.size() >= lootCountMost ? null   // "just two cans", 2026-11-28
                : NpcHands.nextWanted(NpcHands.allContents(box), lootTags, this, noRoom);
            lootNoRoom |= noRoom[0];
            if (next == null && sweeping) {
                List<InventoryItem> left = NpcHands.allContents(box);
                sweepLeft.addAll(left);
                sweepSearched++;
                if (!lootNoRoom) {
                    recentLoots.put(sweepKey(box), String.join(",", lootTags) + "|" + left.size() + "|" + System.currentTimeMillis());
                }
                stopLootAnimation();
                if (!lootTaken.isEmpty() || lootNoRoom || sweepSearched >= SWEEP_MOST_BOXES) {
                    endSweep();
                } else {
                    sweepBox = null;
                    lootReport = "searched=" + sweepSearched;
                }
                return;
            }
            if (next == null) {
                List<InventoryItem> left = NpcHands.allContents(box);
                if (!lootNoRoom) {
                    recentLoots.put(lootKey, String.join(",", lootTags) + "|" + left.size() + "|" + System.currentTimeMillis());
                }
                endLoot(!lootTaken.isEmpty() ? (lootNoRoom ? "loot_full" : "loot_done")
                    : lootNoRoom ? "loot_full" : left.isEmpty() ? "loot_empty" : "loot_nothing", NpcHands.summary(left, LOOT_LIST_MOST));
                return;
            }
            NpcHands.take(next, this);
            lootTaken.add(next.getDisplayName());
        } else if (lootInside && ground.get(0).getItem() instanceof zombie.inventory.types.InventoryContainer bag
                && bag.getInventory() != null) {
            // A bag lying there, searched where it lies: what the tags want out of it, the bag left in place.
            zombie.inventory.ItemContainer inside = bag.getInventory();
            InventoryItem next = lootTaken.size() >= lootCountMost ? null
                : NpcHands.nextWanted(new ArrayList<>(inside.getItems()), lootTags, this, noRoom);
            lootNoRoom |= noRoom[0];
            if (next == null) {
                List<InventoryItem> left = new ArrayList<>(inside.getItems());
                if (lootNoRoom && lootTaken.isEmpty()) {
                    for (InventoryItem item : left) {
                        for (String tag : lootTags) if (lootHeavy.isEmpty() && NpcHands.wants(item, tag)) lootHeavy = heavyNote(item);
                    }
                }
                endLoot(!lootTaken.isEmpty() ? (lootNoRoom ? "loot_full" : "loot_done")
                    : lootNoRoom ? "loot_full" : left.isEmpty() ? "loot_empty" : "loot_nothing", NpcHands.summary(left, LOOT_LIST_MOST));
                return;
            }
            NpcHands.take(next, this);
            lootTaken.add(next.getDisplayName());
        } else {
            IsoWorldInventoryObject next = null;
            for (IsoWorldInventoryObject thing : ground) {
                if (getInventory().hasRoomFor(this, thing.getItem()) && NpcHands.fitsLoad(this, thing.getItem())) {
                    next = thing;
                    break;
                }
                lootNoRoom = true;
                if (lootHeavy.isEmpty()) lootHeavy = heavyNote(thing.getItem());
            }
            if (next == null || lootTaken.size() >= lootCountMost) {
                endLoot(lootTaken.isEmpty() || lootNoRoom ? "loot_full" : "loot_done");
                return;
            }
            lootTaken.add(next.getItem().getDisplayName());
            NpcHands.pickUp(next, this);
        }
        lootSeconds = LOOT_ITEM_SECONDS;
    }

    /** "<name> weighs 5.5 and you carry 14.2 of the 14.0 you can": why one thing could not be added, for her report. */
    private String heavyNote(InventoryItem item) {
        if (item == null) return "";
        java.util.Locale l = java.util.Locale.ROOT;
        return String.valueOf(item.getDisplayName()).replaceAll("[|;,=/]", " ") + " weighs " + String.format(l, "%.1f", item.getUnequippedWeight())
            + " and you carry " + String.format(l, "%.1f", getInventory().getCapacityWeight()) + " of the "
            + String.format(l, "%.1f", (float) getMaxWeight()) + " you can";
    }

    /** The building search's end: what she took over all of it, and what was left in what she opened. */
    private void endSweep() {
        String result = !lootTaken.isEmpty() ? (lootNoRoom ? "loot_full" : "loot_done")
            : lootNoRoom ? "loot_full"
            : sweepSearched == 0 ? (sweepUnreachable > 0 ? "loot_unreachable" : "loot_empty")
            : sweepLeft.isEmpty() ? "loot_empty" : "loot_nothing";
        endLoot(result, NpcHands.summary(sweepLeft, LOOT_LIST_MOST));
    }

    /** The nearest container in the building on her floor that this search has not opened, skipping
     * those she went through for the same things in the last few minutes with nothing changed since. */
    private IsoObject nextSweepBox() {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) return null;
        BuildingDef def = null;
        var defs = IsoWorld.instance.getMetaGrid().getBuildings();
        for (int i = 0; i < defs.size(); i++) {
            if (defs.get(i).getID() == sweepBuilding) {
                def = defs.get(i);
                break;
            }
        }
        if (def == null) return null;
        IsoObject best = null;
        double bestGap = Double.MAX_VALUE;
        for (int x = def.getX(); x < def.getX2(); x++) {
            for (int y = def.getY(); y < def.getY2(); y++) {
                IsoGridSquare square = getCell().getGridSquare(x, y, mine.getZ());
                if (square == null || square.getBuildingDef() != def) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject object = objects.get(i);
                    if (object.getContainerCount() == 0 || sweepVisited.contains(object) || recentlySwept(object)) continue;
                    double gap = Math.hypot(x + 0.5 - getX(), y + 0.5 - getY());
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = object;
                    }
                }
            }
        }
        return best;
    }

    private boolean recentlySwept(IsoObject box) {
        String seen = recentLoots.get(sweepKey(box));
        if (seen == null) return false;
        String[] parts = seen.split("\\|");
        return parts.length == 3 && parts[0].equals(String.join(",", lootTags))
            && Integer.parseInt(parts[1]) == NpcHands.allContents(box).size()
            && System.currentTimeMillis() - Long.parseLong(parts[2]) < RECENT_LOOT_MS;
    }

    private static String sweepKey(IsoObject box) {
        IsoGridSquare square = box.getSquare();
        return "s" + square.getX() + "_" + square.getY() + "_" + square.getZ() + "_" + square.getObjects().indexOf(box);
    }

    /** The same search of this container in the last few minutes, with nothing in it changed since. */
    private boolean searchedAlready(IsoObject box) {
        String seen = recentLoots.get(lootKey);
        if (seen == null) {
            return false;
        }
        String[] parts = seen.split("\\|");
        return parts.length == 3 && parts[0].equals(String.join(",", lootTags))
            && Integer.parseInt(parts[1]) == NpcHands.allContents(box).size()
            && System.currentTimeMillis() - Long.parseLong(parts[2]) < RECENT_LOOT_MS;
    }

    /** Close enough to reach in: beside it on her floor, with no wall between. */
    private boolean inLootReach(IsoGridSquare there) {
        IsoGridSquare mine = getCurrentSquare();
        return mine != null && mine.getZ() == there.getZ()
            && Math.hypot(getX() - (there.getX() + 0.5f), getY() - (there.getY() + 0.5f)) <= LOOT_REACH_TILES
            && (mine == there || !mine.isWallTo(there));
    }

    /** The nearest open square beside it (or its own, when free) not tried yet; null when none is left. */
    private IsoGridSquare nextLootSpot(IsoGridSquare there) {
        IsoGridSquare best = null;
        double bestGap = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                IsoGridSquare spot = getCell().getGridSquare(there.getX() + dx, there.getY() + dy, there.getZ());
                if (spot == null || lootSpotsTried.contains(spot) || !spot.isFree(false)
                        || (spot != there && spot.isWallTo(there))) {
                    continue;
                }
                // Straight in front before a corner: a diagonal reach goes round corners.
                double gap = Math.hypot(spot.getX() - getX(), spot.getY() - getY()) + (dx != 0 && dy != 0 ? 3 : 0);
                if (gap < bestGap) {
                    bestGap = gap;
                    best = spot;
                }
            }
        }
        if (best != null) {
            lootSpotsTried.add(best);
        }
        return best;
    }

    private static final double BODY_SETTLE_TILES = 1.5;
    private static final int VEHICLE_PART_WALKS = 2;

    /** The dead body a "k" key names (its identity, as the scan gave it), looked up once near her and
     * kept while it still lies on its square; null when gone. */
    private IsoObject findBody() {
        if (lootBody != null) {
            IsoGridSquare square = lootBody.getSquare();
            if (square != null && square.getStaticMovingObjects().contains(lootBody)) return lootBody;
            lootBody = null;
            return null;
        }
        // "k<x>_<y>_<z>_<n>": the n-th body on that square; else the body nearest that spot within a
        // tile and a half (a ragdoll can settle next door).
        String[] parts = lootKey.substring(1).split("_");
        int x, y, z, nth;
        try {
            x = Integer.parseInt(parts[0]);
            y = Integer.parseInt(parts[1]);
            z = Integer.parseInt(parts[2]);
            nth = parts.length > 3 ? Integer.parseInt(parts[3]) : 1;
        } catch (RuntimeException e) {
            return null;
        }
        IsoGridSquare spot = getCell().getGridSquare(x, y, z);
        if (spot != null) {
            int seen = 0;
            var still = spot.getStaticMovingObjects();
            for (int i = 0; i < still.size(); i++) {
                if (still.get(i) instanceof zombie.iso.objects.IsoDeadBody body && !body.isAnimal() && ++seen == nth) {
                    lootBody = body;
                    return body;
                }
            }
        }
        zombie.iso.objects.IsoDeadBody best = null;
        double bestGap = BODY_SETTLE_TILES;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                IsoGridSquare square = getCell().getGridSquare(x + dx, y + dy, z);
                if (square == null) continue;
                var still = square.getStaticMovingObjects();
                for (int i = 0; i < still.size(); i++) {
                    if (still.get(i) instanceof zombie.iso.objects.IsoDeadBody body && !body.isAnimal()) {
                        double gap = Math.hypot(body.getX() - (x + 0.5), body.getY() - (y + 0.5));
                        if (gap <= bestGap) {
                            best = body;
                            bestGap = gap;
                        }
                    }
                }
            }
        }
        lootBody = best;
        return best;
    }

    private zombie.vehicles.BaseVehicle findVehicle() {
        for (zombie.vehicles.BaseVehicle vehicle : getCell().getVehicles()) {
            if (lootKey.equals(Surroundings.vehicleKey(vehicle))) return vehicle;
        }
        return null;
    }

    /** The door that shuts a vehicle part's container from outside, as the game's own access checks
     * have it (Vehicles.ContainerAccess): the trunk door for the trunk or bed, the seat's own door,
     * the front right door for the glovebox. Null when nothing shuts it. */
    private static zombie.vehicles.VehiclePart doorFor(zombie.vehicles.BaseVehicle vehicle, zombie.vehicles.VehiclePart part) {
        String id = part.getId();
        if (id == null) return null;
        if (id.equals("GloveBox")) return vehicle.getPartById("DoorFrontRight");
        if (part.getContainerSeatNumber() >= 0) return vehicle.getPassengerDoor(part.getContainerSeatNumber());
        if (id.startsWith("TruckBed")) {
            zombie.vehicles.VehiclePart door = vehicle.getPartById("TrunkDoor");
            if (door == null) door = vehicle.getPartById("DoorRear");
            return door;
        }
        return null;
    }

    /**
     * A vehicle search, part by part (trunk, glovebox, seats), nearest first: she walks to the part's
     * side of the vehicle, opens the door that shuts it when it is not locked (she has no keys and
     * breaks nothing), takes what the tags want, and closes the doors she opened when she is done.
     */
    private void steerVehicleLoot() {
        if (lootVehicle == null) {
            lootVehicle = findVehicle();
            if (lootVehicle == null) {
                lootStep("gone");
                endLoot("loot_gone");
                return;
            }
            List<double[]> found = new ArrayList<>();
            for (int i = 0; i < lootVehicle.getPartCount(); i++) {
                zombie.vehicles.VehiclePart part = lootVehicle.getPartByIndex(i);
                if (part.getItemContainer() == null || part.getArea() == null || "GasTank".equals(part.getId())
                        || part.getItemContainer().getCapacity() <= 0) {
                    continue;
                }
                Vector2 centre = lootVehicle.getAreaCenter(part.getArea());
                if (centre == null) continue;
                found.add(new double[]{i, Math.hypot(centre.x - getX(), centre.y - getY())});
            }
            found.sort((a, b) -> Double.compare(a[1], b[1]));
            for (double[] f : found) vehicleParts.add((int) f[0]);
            if (vehicleParts.isEmpty()) {
                // A burnt-out wreck has no trunk, glovebox or seats left: nothing to search, not "unreachable".
                lootStep("vehicle: nothing to search");
                lootReport = "";
                endLoot("loot_empty", "", false, "parts");
                return;
            }
        }
        if (!getCell().getVehicles().contains(lootVehicle)) {
            lootStep("gone");
            endLoot(lootTaken.isEmpty() ? "loot_gone" : "loot_done");
            return;
        }
        if (vehiclePart < 0) {
            stopLootAnimation();
            if (vehicleParts.isEmpty() || lootNoRoom || lootTaken.size() >= LOOT_MOST_ITEMS) {
                endVehicleLoot();
                return;
            }
            vehiclePart = vehicleParts.remove(0);
            lootSpot = null;
            vehicleWalks = 0;
            failures = 0;
            retryIn = 0;
            lootStep("vehicle: next " + lootVehicle.getPartByIndex(vehiclePart).getId());
        }
        zombie.vehicles.VehiclePart part = lootVehicle.getPartByIndex(vehiclePart);
        String area = part.getArea();
        if (!lootVehicle.isInArea(area, this)) {
            stopLootAnimation();
            if (walking || retryIn > 0) {
                lootStep(walking ? "walking to the " + part.getId() : "waiting to retry");
                return;
            }
            Vector2 centre = lootVehicle.getAreaCenter(area);
            if (centre == null || vehicleWalks >= VEHICLE_PART_WALKS) {
                // Walked there twice and still not beside it, or no way there: the next part.
                lootStep("vehicle: cannot reach the " + part.getId());
                vehiclePart = -1;
                return;
            }
            vehicleWalks++;
            lootSpot = getCell().getGridSquare((int) Math.floor(centre.x), (int) Math.floor(centre.y), (int) Math.floor(lootVehicle.getZ()));
            if (lootSpot == null) {
                vehiclePart = -1;
                return;
            }
            goalX = centre.x;
            goalY = centre.y;
            goalZ = lootSpot.getZ();
            requestWalk();
            return;
        }
        if (walking) {
            stopPath("looting");
        }
        if (nearestZombie(BANDAGE_SAFE_TILES) != null) {
            lootStep("zombie close, waiting");
            stopLootAnimation();
            return;
        }
        zombie.inventory.ItemContainer container = part.getItemContainer();
        if (!lootAnimating) {
            zombie.vehicles.VehiclePart door = doorFor(lootVehicle, part);
            if (door != null && door.getDoor() != null && door.getInventoryItem() != null && !door.getDoor().isOpen()) {
                if (door.getDoor().isLocked()) {
                    lootStep("vehicle: " + door.getId() + " locked");
                    if (!vehicleLocked.contains(partWords(part))) vehicleLocked.add(partWords(part));
                    vehiclePart = -1;
                    return;
                }
                door.getDoor().setOpen(true);
                lootVehicle.playPartSound(door, this, "Open");
                lootVehicle.transmitPartDoor(door);
                doorsOpened.add(door);
            }
            if (!lootVehicle.canAccessContainer(vehiclePart, this)) {
                lootStep("vehicle: no way into the " + part.getId());
                vehiclePart = -1;
                return;
            }
            if (!container.isExplored()) {
                IsoPlayer player = IsoPlayer.players[0];   // getInstance() is whoever is updating: her, in her own update
                zombie.inventory.ItemPickerJava.fillContainer(container, player != null ? player : this);
                container.setExplored(true);
            }
            vehicleOpened++;
            faceLocation(lootVehicle.getX(), lootVehicle.getY());
            lootPose("Mid");
            lootStep("opening the " + part.getId());
            lootSeconds = LOOT_OPEN_SECONDS;
            return;
        }
        if ((lootSeconds -= frameSeconds()) > 0) {
            return;
        }
        boolean[] noRoom = {false};
        InventoryItem next = lootTaken.size() >= LOOT_MOST_ITEMS ? null
            : NpcHands.nextWanted(new ArrayList<>(container.getItems()), lootTags, this, noRoom);
        lootNoRoom |= noRoom[0];
        if (next == null) {
            vehicleLeft.addAll(container.getItems());
            vehiclePart = -1;
            return;
        }
        lootStep("taking");
        NpcHands.take(next, this);
        lootTaken.add(next.getDisplayName());
        lootSeconds = LOOT_ITEM_SECONDS;
    }

    /** "trunk", "glovebox", "front left seat": how she would say it. */
    private static String partWords(zombie.vehicles.VehiclePart part) {
        String id = part.getId() == null ? "" : part.getId();
        if (id.startsWith("TruckBed")) return "trunk";
        if (id.equals("GloveBox")) return "glovebox";
        if (id.startsWith("Seat")) {
            return id.substring(4).replaceAll("([a-z])([A-Z])", "$1 $2").toLowerCase(java.util.Locale.ROOT) + " seat";
        }
        return id.toLowerCase(java.util.Locale.ROOT);
    }

    private void endVehicleLoot() {
        String left = NpcHands.summary(vehicleLeft, LOOT_LIST_MOST);
        String result = !lootTaken.isEmpty() ? (lootNoRoom ? "loot_full" : "loot_done")
            : lootNoRoom ? "loot_full"
            : vehicleOpened == 0 ? (!vehicleLocked.isEmpty() ? "loot_locked" : "loot_unreachable")
            : vehicleLeft.isEmpty() ? "loot_empty" : "loot_nothing";
        endLoot(result, left);
    }

    private void closeVehicleDoors() {
        if (lootVehicle != null) {
            for (zombie.vehicles.VehiclePart door : doorsOpened) {
                if (door.getDoor() != null && door.getDoor().isOpen()) {
                    door.getDoor().setOpen(false);
                    lootVehicle.playPartSound(door, this, "Close");
                    lootVehicle.transmitPartDoor(door);
                }
            }
        }
        doorsOpened.clear();
    }

    private void startLootAnimation(IsoObject box, IsoGridSquare there) {
        lootAnimating = true;
        setHideWeaponModel(true);
        if (box != null) {
            faceThisObject(box);
        } else {
            faceLocation(there.getX() + 0.5f, there.getY() + 0.5f);
        }
        String position = box == null || box instanceof zombie.iso.objects.IsoDeadBody ? "Low"
            : box.getContainerByIndex(0).getContainerPosition();
        lootPose(position == null ? "Mid" : position);
    }

    private void lootPose(String position) {
        lootAnimating = true;
        setHideWeaponModel(true);
        setVariable("PerformingAction", "Loot");
        setVariable("LootPosition", position);
        setVariable("IsPerformingAnAction", true);
        reportEvent("EventLootItem");
    }

    private void stopLootAnimation() {
        if (lootAnimating) {
            lootAnimating = false;
            setHideWeaponModel(false);
            clearVariable("PerformingAction");
            clearVariable("LootPosition");
            setVariable("IsPerformingAnAction", false);
        }
    }

    private void endLoot(String result) {
        endLoot(result, "");
    }

    private void endLoot(String result, String left) {
        endLoot(result, left, false);
    }

    private void endLoot(String result, String left, boolean zombie) {
        endLoot(result, left, zombie, "");
    }

    /** nothing: why there was nothing to search ("parts": a vehicle with no parts left that hold things). */
    private void endLoot(String result, String left, boolean zombie, String nothing) {
        stopLootAnimation();
        closeVehicleDoors();
        looting = false;
        String took = NpcHands.summaryOfNames(lootTaken, 10);
        lootReport = "took=" + took + (left.isEmpty() ? "" : ",left=" + left) + (zombie ? ",stopped=zombie" : "")
            + (sweeping ? ",searched=" + sweepSearched : "")
            + (vehicleLocked.isEmpty() ? "" : ",locked=" + String.join("/", vehicleLocked))
            + (nothing.isEmpty() ? "" : ",nothing=" + nothing)
            + (lootHeavy.isEmpty() || !lootTaken.isEmpty() ? "" : ",heavy=" + lootHeavy);
        sweeping = false;
        sweepBox = null;
        System.out.println("[LLMNPC] loot " + lootKey + " " + result + " " + lootReport);
        stopPath(result);
    }

    private boolean safeToBandage() {
        return nearestZombie(BANDAGE_SAFE_TILES) == null
            || (patient == this && isUrgent() && nearestZombie(CRITICAL_ZOMBIE_TILES) == null);
    }

    private void endTreat(String result) {
        stopTreatAnimation();
        treating = false;
        if (bandagingReflex) {
            bandagingReflex = false;
            resumeOrder();
        } else {
            stopPath(result);
        }
    }

    private void resumeOrder() {
        stopPath(resumeResult);
        if (walkOrder) {
            requestWalk();
        }
    }

    private void startFlee(boolean ordered) {
        breakingContact = false;
        fleeHeading = Double.NaN;
        fleeOrdered = ordered;
        fleeing = true;
        fleeSeconds = 0;
        fleeTurn = 0;
        failures = 0;
        repathIn = 0;
        stopPath(ordered ? "escaping" : "fleeing");
    }

    private void steerFlee() {
        fleeSeconds += frameSeconds();
        // Dying, she only needs room to bandage, not to get clean away.
        // A crowd still around means keep going, even dying: there is no room to bandage yet.
        boolean anyNear = nearestZombie(isUrgent() && stance < 2 ? URGENT_RUN_TILES : FLEE_SAFE_TILES) != null;
        // While the crowd in view is still too big she keeps going: stopping at the safe
        // distance only to flee again a moment later made her run in short bursts.
        boolean crowd = stance == 2 && !(isUrgent() && !anyNear);
        repathIn -= frameSeconds();
        if (!walking && !wayOut()) {
            endFlee("flee_failed");   // ordered or not, there is nowhere to run: she fights
            return;
        }
        if ((!anyNear && !crowd) || fleeSeconds >= FLEE_LIMIT_SECONDS) {
            endFlee(anyNear || crowd ? "flee_failed" : "fled");
        } else if (!walking || (repathIn <= 0 && remainingPathTiles() < FLEE_REPATH_NEAR_TILES)) {
            // A new route only as the old one runs out; asking mid-run left her standing
            // while the route was worked out.
            repathIn = FLEE_REPATH_SECONDS;
            String result = lastResult;
            startPath();
            lastResult = result;
            runAway();
        }
    }

    private float remainingPathTiles() {
        PathFindBehavior2 path = getPathFindBehavior2();
        return (float) Math.hypot(path.getTargetX() - getX(), path.getTargetY() - getY());
    }

    /** Heads directly away from the zombies she sees; fleeTurn bends that after a blocked path. */
    private void runAway() {
        // Away from every zombie in sight, nearer ones counting more. Only those within the
        // safe distance used to count, so once she was past it the heading fell back to due
        // east and she could run straight back into the crowd.
        float awayX = 0;
        float awayY = 0;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead()) {
                float gap = Math.max(1.0f, DistTo(zombie));
                awayX += (getX() - zombie.getX()) / (gap * gap);
                awayY += (getY() - zombie.getY()) / (gap * gap);
            }
        }
        if (awayX == 0 && awayY == 0) {
            if (Double.isNaN(fleeHeading)) {
                return;                      // nothing in sight and no way known: keep the current route
            }
        } else {
            fleeHeading = Math.atan2(awayY, awayX);
            // Toward him when he is on the far side from them: she ran 38 tiles off from him with the crowd on
            // one side (2026-11-27). Not when the way to him leads into them.
            IsoGameCharacter him = followTarget != null ? followTarget : IsoPlayer.players[0];
            if (him != null && him != this && !him.isDead() && Math.abs(him.getZ() - getZ()) < 0.5f) {
                double toX = him.getX() - getX(), toY = him.getY() - getY();
                double gap = Math.hypot(toX, toY);
                if (gap > 1.0 && gap < 40.0) {
                    double ax = Math.cos(fleeHeading), ay = Math.sin(fleeHeading);
                    double px = toX / gap, py = toY / gap;
                    if (ax * px + ay * py > 0.2) fleeHeading = Math.atan2(ay + 2 * py, ax + 2 * px);
                }
            }
        }
        double angle = fleeHeading + fleeTurn;
        getPathFindBehavior2().pathToLocationF(getX() + (float) (Math.cos(angle) * FLEE_DISTANCE_TILES),
            getY() + (float) (Math.sin(angle) * FLEE_DISTANCE_TILES), getZ());
    }

    private void endFlee(String result) {
        fleeing = false;
        regroupSeconds = fleeOrdered ? 0 : REGROUP_SECONDS;   // do not run straight back into them
        if (fleeOrdered) {
            stopPath(result);
        } else {
            resumeOrder();
        }
    }

    private void endFight(String result) {
        endCharge(false);
        backedSeconds = 0;
        breakingContact = false;
        brokeFrom = null;
        holdTarget = null;
        aimTarget = null;
        approachTarget = null;
        spotFor = null;
        aimRaised = false;
        caughtSeconds = 0;
        if (defending) {
            defending = false;
            resumeOrder();
        } else {
            fighting = false;
            stopPath(result);
        }
    }

    /**
     * Leaves a zombie she cannot get at for a while. Only ever after a failed route or
     * swings that cannot land from where she can stand; never in an open fight.
     */
    private void ignore(IsoZombie zombie) {
        ignoredTarget = zombie;
        ignoredSeconds = IGNORE_TARGET_SECONDS;
        ignoredX = zombie.getX();
        ignoredY = zombie.getY();
        System.out.println("[LLMNPC] leaving the zombie at " + (int) ignoredX + "," + (int) ignoredY + " for now");
    }

    private void steerFight() {
        // A left zombie that has moved (knocked loose, or out of its corner) is no longer
        // stuck: she takes it on again at once (the author saw her keep ignoring a freed one).
        if (ignoredTarget != null && ((ignoredSeconds -= frameSeconds()) <= 0
                || Math.hypot(ignoredTarget.getX() - ignoredX, ignoredTarget.getY() - ignoredY) > IGNORE_RELEASE_TILES)) {
            ignoredTarget = null;
            spotFor = null;
        }
        if (wantedTarget != null && !defending && (wantedTarget.isDead() || !getCell().getZombieList().contains(wantedTarget))) {
            // The one he marked is down: this fight was for it alone.
            System.out.println("[LLMNPC] fight: the marked one is down");
            wantedTarget = null;
            endFight(zombieInSight() ? "held" : "clear");
            return;
        }
        if (retryIn > 0) {
            // Waiting to try a way that just failed (furniture, a wall): ready, facing the
            // nearest one, not standing idle as if frozen.
            IsoZombie near = nearestStanding(ENGAGE_TILES);
            if (near != null) {
                vars.aiming = aimRaised = true;
            fightBranch = "retryWait";
                face(near);
            }
            return;
        }
        if (breakingContact || shouldBreakContact()) {
            fightBranch = "breakContact";
            steerRetreat();
            return;
        }
        // A gun reaches further than the 5 tiles she takes a zombie on with a bat: defending
        // with only 5, she held fire until they were nearly on her.
        HandWeapon loaded = loadedGun();
        // An empty gun with rounds to load is still a gun fight: she makes room and reloads.
        // Treated as unarmed, the fight ended, she walked back into them, ran, and looped.
        boolean reloadable = loaded == null && gunInHands() != null && hasRounds(gunInHands());
        // With a gun the fight lasts while one stands within GUN_HOLD_TILES: her run to make
        // room ends further off than her shooting range, and with only that range she took
        // the fight as over and walked back to the player through them.
        boolean restrained = defending && restrained();
        IsoZombie standing = nearestStanding(!defending ? ORDERED_FIGHT_TILES
            : restrained ? DEFEND_TRIGGER_TILES
            : fightStance == 2 ? Math.max(HUNT_TILES, loaded != null || reloadable ? GUN_HOLD_TILES : 0)
            : loaded != null || reloadable ? GUN_HOLD_TILES : ENGAGE_TILES);
        // The one she just ran from is behind her and out of her sight: forgotten, the fight
        // ended, she followed the player back into it and ran again, round and round.
        if (standing == null && !restrained) {
            standing = rememberedThreat(loaded != null || reloadable ? GUN_HOLD_TILES : ENGAGE_TILES * 2);
        }
        // A gun and one inside shooting range: run to make room, then turn and shoot, as a
        // player does. Walking backwards aiming is about a zombie's pace, so she never got
        // clear. One right on her and not reeling is shoved first.
        if (standing != null && gunInHands() != null
                && DistTo(standing) <= (reloadable ? RELOAD_START_TILES : GUN_MIN_TILES)
                && (DistTo(standing) > GUN_SHOVE_REACH_TILES || standing.isStaggerBack() || standing.isKnockedDown())
                && boxedSeconds <= 0 && !ranFromTooOften(standing) && !Double.isNaN(escapeHeading())) {
            foughtAny = true;
            fightBranch = "gunRun";
            steerRetreat();
            return;
        }
        float finishSafe = gunInHands() != null ? GUN_FINISH_SAFE_TILES : FINISH_SAFE_TILES;
        // A downed zombie at her feet while the standing ones are still well off: finish
        // it first, as a player would, rather than leave it to get up behind her.
        // Once she has picked a downed one to finish, she sticks to it unless a standing one
        // comes clearly closer: with both about as far, she flicked between them.
        boolean keep = finishing != null && !finishing.isDead() && finishing.isProne()
            && finishing != ignoredTarget && DistTo(finishing) <= finishReach() + FOCUS_SLACK_TILES
            && (standing == null || DistTo(standing) >= finishSafe - FOCUS_SLACK_TILES);
        // With nothing standing close she goes and finishes downed ones further off too: left
        // lying a few tiles away, she walked back to the player and they got up behind her.
        boolean clearOfStanding = standing == null || DistTo(standing) >= finishSafe;
        IsoZombie downed = keep ? finishing : nearestDowned(clearOfStanding && !restrained ? finishReach() : FINISH_DOWNED_TILES);
        if (downed == null && clearOfStanding && !restrained) {
            downed = rememberedDowned();
        }
        finishing = null;
        if (downed != null && (keep || standing == null || DistTo(standing) >= finishSafe)) {
            finishing = downed;
            if (backing) {
                stopPath(fightResult());
            }
            foughtAny = true;
            fightBranch = "finishDowned";
            attackTarget(downed);
            return;
        }
        if (standing != null && loaded != null && canShoot(standing)) {
            // the author's rule: shoot the nearest and stick to it. She switches only when another
            // breaks into the danger zone while hers is outside it, or another is about to
            // reach her first. Switching to whichever was nearest restarted her aim.
            IsoZombie sights = aimTarget;
            boolean valid = sights != null && sights != standing && !sights.isDead() && !sights.isProne()
                && sameFloor(sights) && canShoot(sights);
            boolean intruder = valid && DistTo(standing) <= GUN_DANGER_TILES && DistTo(sights) > GUN_DANGER_TILES;
            boolean onTop = valid && DistTo(standing) <= GUN_CLOSE_THREAT_TILES && DistTo(standing) < DistTo(sights);
            foughtAny = true;
            fightBranch = "shoot";
            shoot(valid && !intruder && !onTop ? sights : standing);
            return;
        }
        // From a height with a gun: the ones below are shot from where she stands (shootBelow).
        if (standing == null && !defending && (loaded != null || reloadable)) {
            IsoZombie below = nearestBelow(GUN_HOLD_TILES);
            if (below != null) {
                edgeWalking = false;
                foughtAny = true;
                fightBranch = "fromAbove";
                shootBelow(below, loaded);
                return;
            }
            if (stepToSeeBelow()) {
                fightBranch = "edge";
                lastResult = fightResult();
                return;
            }
        }
        aimTarget = null;
        if (standing != null) {
            foughtAny = true;
            fightBranch = "kite";
            kite(standing);
            return;
        }
        IsoZombie target = pickTarget(!defending ? ORDERED_FIGHT_TILES
            : restrained ? DEFEND_TRIGGER_TILES
            : orderHoldSeconds > 0 && (walkOrder || followTarget != null) ? BLOCKING_TILES : DEFEND_CHASE_TILES);
        if (target == null) {
            // Defending, with more still coming down the street: hold here facing them
            // rather than walk back to the player and turn round again for each one.
            IsoZombie coming = defending && orderHoldSeconds <= 0 && !restrained ? nearestStanding(GUARD_TILES) : null;
            if (coming != null && DistTo(coming) < guardGap - GUARD_PROGRESS_TILES) {
                guardGap = DistTo(coming);   // it is still closing in
                guardSeconds = 0;
            }
            if (coming != null && (guardSeconds += frameSeconds()) < GUARD_SECONDS) {
                if (walking) {
                    stopPath(fightResult());
                }
                lastResult = fightResult();
                vars.aiming = aimRaised;     // waiting for the next one, the bat stays where it was
                fightBranch = "guard";
                face(coming);
                return;
            }
            guardGap = Float.MAX_VALUE;
            guardSeconds = 0;
            if (!defending && (targetArea != null || guardOrder)) {
                // Ordered to fight what enters an area, or what comes ("when the door opens, shoot what comes
                // out"): none there yet, so she holds and waits for them. The brain's mission decides when this ends.
                if (walking) {
                    stopPath("guarding");
                }
                lastResult = "guarding";
                fightBranch = "guardArea";
                return;
            }
            // Told to fight one she knows is there but cannot see yet (playthrough, 2026-12-14: "one's right on
            // you!", then fight failed at once, "no zombies in sight", five times): she goes toward it for a few
            // seconds; once in view, it is fought as usual.
            IsoZombie unseen = !defending && !foughtAny && (seekSeconds += frameSeconds()) < SEEK_SECONDS ? nearestUnseen() : null;
            if (unseen != null) {
                fightBranch = "seek";
                if (!walking || (repathIn -= frameSeconds()) <= 0) {
                    repathIn = FIGHT_REPATH_SECONDS;
                    startPath();
                    getPathFindBehavior2().pathToLocationF(unseen.getX(), unseen.getY(), unseen.getZ());
                }
                lastResult = fightResult();
                return;
            }
            seekSeconds = 0;
            fightBranch = "clear";
            // "clear" only when she sees none at all: with some still in view further off or
            // lying down, the brain was told none were left and said "all clear".
            endFight(!foughtAny ? "none_seen" : zombieInSight() ? "held" : "clear");
            return;
        }
        guardGap = Float.MAX_VALUE;
        guardSeconds = 0;
        foughtAny = true;
            fightBranch = "attack";
        attackTarget(target);
    }

    /**
     * The zombie she last ran from, while it still stands within range and has not been
     * out of her sight too long. Seen again, it is simply one she sees.
     */
    private IsoZombie rememberedThreat(float range) {
        IsoZombie z = brokeFrom;
        if (z == null) {
            return null;
        }
        brokeFromUnseen = spottedList.contains(z) ? 0 : brokeFromUnseen + frameSeconds();
        if (z.isDead() || !sameFloor(z) || DistTo(z) > GUN_HOLD_TILES
                || brokeFromUnseen > BROKE_FROM_MEMORY_SECONDS) {
            brokeFrom = null;
            return null;
        }
        return !z.isProne() && DistTo(z) <= range ? z : null;
    }

    /**
     * The one she ran from, knocked down by her shove: it gets up again, so she goes back
     * and finishes it. Lying 12 tiles off it was out of her finishing reach, the fight
     * ended, she followed the player back to it, it got up beside her, and she ran again.
     */
    private IsoZombie rememberedDowned() {
        rememberedThreat(GUN_HOLD_TILES);
        IsoZombie z = brokeFrom;
        return z != null && z.isProne() && z != ignoredTarget ? z : null;
    }

    /** Any zombie, standing or down, that she can see. */
    private boolean zombieInSight() {
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead()) {
                return true;
            }
        }
        return false;
    }

    private IsoZombie nearestDowned(float range) {
        IsoZombie nearest = null;
        float best = range;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && zombie.isProne() && zombie != ignoredTarget
                    && sameFloor(zombie) && DistTo(zombie) <= best && ruleAllows(zombie)) {
                nearest = zombie;
                best = DistTo(zombie);
            }
        }
        return nearest;
    }

    /** Goes to the target and hits it; a downed one gets the foot from right beside it. */
    private static final float SEEK_SECONDS = 8.0f;
    private static final float SEEK_NEAR_HER_TILES = 6.0f, SEEK_NEAR_HIM_TILES = 4.0f, SEEK_MOST_TILES = 12.0f;
    private float seekSeconds;

    /** A zombie on her floor that she does not see: within SEEK_NEAR_HER_TILES of her, or close to the player. */
    private IsoZombie nearestUnseen() {
        IsoPlayer player = IsoPlayer.players[0];
        IsoZombie best = null;
        float bestGap = Float.MAX_VALUE;
        for (IsoZombie zombie : getCell().getZombieList()) {
            if (zombie.isDead() || OtherNpcs.is(zombie) || !sameFloor(zombie) || !ruleAllows(zombie)) continue;
            if (zombie == wantedTarget) return zombie;   // the marked one is gone toward however far it is
            float gap = DistTo(zombie);
            boolean nearHim = player != null && player != this && !player.isDead() && player.DistTo(zombie) <= SEEK_NEAR_HIM_TILES;
            if (gap > SEEK_MOST_TILES || (gap > SEEK_NEAR_HER_TILES && !nearHim)) continue;
            if (gap < bestGap) {
                bestGap = gap;
                best = zombie;
            }
        }
        return best;
    }

    private void attackTarget(IsoZombie target) {
        if (target != lastTarget) {
            stompNeeded = false;
        }
        giveUpOnUnhurtDownedTarget(target);
        if (DistTo(target) <= (stompNeeded ? STOMP_REACH_TILES : reach())) {
            if (walking) {
                stopPath(fightResult());
            }
            swingAt(target);
        } else if (spotFor == target && walking) {
            return;                          // on her way to a spot beside it, within reach
        } else if (!walking || (repathIn -= frameSeconds()) <= 0) {
            repathIn = FIGHT_REPATH_SECONDS;
            startPath();
            lastResult = fightResult();
            getPathFindBehavior2().pathToLocationF(target.getX(), target.getY(), target.getZ());
        }
    }

    /** A standing zombie chasing her within this range: she turns to face it before it arrives. */
    private boolean zombieComingFor(float range) {
        for (IsoMovingObject seen : spottedList) {
            // On her floor only, as the fight this starts takes on only those (nearestStanding). One in view on the
            // ground below a roof started that fight and ended it every frame, with none to fight, and whatever she
            // was doing up there never got its turn (2026-12-17: at the roof's edge with a line on one at the
            // ladder's foot, she stood and did not shoot).
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && !zombie.isProne() && sameFloor(zombie)
                    && DistTo(zombie) <= range && ruleAllows(zombie)) {
                return true;
            }
        }
        return false;
    }

    /** For tests: what her movement controls are doing this frame. */
    private float blankAnimSeconds;
    private String blankSeen;
    private long stillRebuiltAt;
    private static final float BLANK_ANIM_SECONDS = 2.5f;

    /**
     * Caught in an action with no animation (2026-12-14: her action "climbing over a fence", her animation state
     * blank, after the game was paused mid-climb): the action ends only when its animation does, so she stood there
     * for good, walking on the spot and stepped along a tile at a time. Back to idle; her walk starts again.
     */
    // Over a tall fence (2026-12-20: she tried and failed, every time). The game rolls whether a climb succeeds
    // only for the player at the keyboard; for her nothing was rolled, so "success" stayed false and no climb of
    // hers could ever succeed. The same roll, by the game's own numbers (her strength, fitness, load, traits), is
    // kept ready for her: she can still fail a climb, as he can, and tired she fails more.
    private float climbRollIn;

    private void rollClimb() {
        // Rolled afresh a few times a second while she is not climbing, so a climb uses her state as it is then
        // (rolled once after the last climb, a rest in between did not count: 2026-12-21).
        if (isCurrentState(zombie.ai.states.ClimbOverWallState.instance()) || (climbRollIn -= frameSeconds()) > 0) return;
        climbRollIn = 0.25f;
        boolean struggle = false, success = true;
        if (!zombie.SandboxOptions.instance.easyClimbing.getValue()) {
            int fail = getClimbingFailChanceInt();
            struggle = zombie.core.random.Rand.NextBool(fail / 2);
            success = false;
            if (fail > 0) {
                success = !zombie.core.random.Rand.NextBool(fail);
            } else if (getMoodles().getMoodleLevel(zombie.scripting.objects.MoodleType.HEAVY_LOAD) == 0) {
                success = zombie.core.random.Rand.Next(100) <= Math.max(1, getPerkLevel(zombie.characters.skills.PerkFactory.Perks.Strength));
            }
        }
        setClimbOverWallStruggle(struggle);
        setClimbOverWallSuccess(success);
    }

    private void watchBlankAnimation() {
        zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator animator = getAdvancedAnimator();
        String root = animator == null ? "-" : animator.getCurrentStateName();
        // Any state, idle too (2026-12-14: frozen in one pose after a failed climb onto a crib, eating and
        // walking on the spot until the save was loaded again): a body with no animation at all is never right.
        boolean blank = (root == null || root.isEmpty()) && getCurrentState() != null && getVehicle() == null
            && !down.active() && !down.rising();
        if (!blank) {
            if (blankSeen != null) System.out.println("[LLMNPC] her animation is back (" + root + ")");
            blankAnimSeconds = 0;
            blankSeen = null;
            return;
        }
        if ((blankAnimSeconds += frameSeconds()) < BLANK_ANIM_SECONDS) return;
        blankAnimSeconds = 0;
        String state = String.valueOf(getCurrentStateName());
        if (state.contains("Climb") || state.equals("PlayerMovementState")) changeState(IdleState.instance());
        String after = rebuildAnimation();
        if (!state.equals(blankSeen)) {
            System.out.println("[LLMNPC] no animation in " + state + " for " + BLANK_ANIM_SECONDS + " s; animation"
                + " rebuilt: " + after);
        }
        blankSeen = state;
    }

    // Small movements while she stands with nothing to do (2026-12-16): the game's own idle fidgets (AnimSets/
    // player/ext: a shift of weight, a rub of the nose, a yawn when tired), played over her idle stance as the game
    // does for the player. Never in a fight, on a job, seated, asleep or with the dead near. A character pack may
    // set its own list (setFidgets).
    private static String[] fidgets = { "1", "2", "3", "4", "5", "ShiftWeight", "ShiftWeight", "BridgeNose", "PullAtCollar",
        "WipeBrow", "ChewNails" };
    private static String[] tiredFidgets = { "Yawn", "TiredStretch", "Yawn", "ShiftWeight" };
    static final float FIDGET_FIRST_SECONDS = 12f, FIDGET_LEAST_SECONDS = 18f, FIDGET_MOST_SECONDS = 55f;
    static final float FIDGET_QUIET_TILES = 12f;
    private float fidgetIn = FIDGET_FIRST_SECONDS;
    private String lastFidget = "";
    private int fidgetCount;

    /** A pack's own idle fidgets: the game's "Ext" names, comma separated; "" keeps the usual ones. */
    public static void setFidgets(String names) {
        if (names == null || names.isBlank()) return;
        fidgets = names.trim().split("\\s*,\\s*");
    }

    public int fidgetCount() {
        return fidgetCount;
    }

    /** Tests only: her next fidget comes in this many seconds of standing idle. */
    public void fidgetSoon(float seconds) {
        fidgetIn = seconds;
    }

    private boolean standingIdle() {
        if (walking || inFight() || fleeing || treating || windowing || care.busy() || care.asleep() || jobs.busy()) return false;
        if (isSitOnGround() || isSittingOnFurniture() || isOnBed() || getVehicle() != null || ride.seated()) return false;
        if (isAiming() || isPlayerMoving() || !getCharacterActions().isEmpty()) return false;
        if (getVariableBoolean("IsPerformingAnAction") || !isCurrentState(IdleState.instance())) return false;
        return nearestZombie(FIDGET_QUIET_TILES) == null;
    }

    private void fidget() {
        if (!standingIdle()) {
            fidgetIn = Math.max(fidgetIn, FIDGET_FIRST_SECONDS);
            return;
        }
        if ((fidgetIn -= frameSeconds()) > 0) return;
        fidgetIn = FIDGET_LEAST_SECONDS + (float) Math.random() * (FIDGET_MOST_SECONDS - FIDGET_LEAST_SECONDS);
        boolean tired = getStats().get(zombie.characters.CharacterStat.FATIGUE) >= 0.6f;
        String[] from = tired && Math.random() < 0.6 ? tiredFidgets : fidgets;
        String pick = from[(int) (Math.random() * from.length)];
        if (pick.equals(lastFidget)) pick = from[(int) (Math.random() * from.length)];
        lastFidget = pick;
        fidgetCount++;
        setVariable("Ext", pick);
        reportEvent("EventDoExt");
    }

    private float strayPoseSeconds;
    private static final float STRAY_POSE_SECONDS = 2.0f;

    /**
     * A resting pose left behind (2026-12-14: a climb onto a crib that never finished left her body "on the
     * bed" while she stood on the floor: she slept upright in a closet, then walked on the spot and ate in one
     * frozen pose until the save was loaded again). On a bed with no bed rest of hers going on, or sat on furniture
     * (she never sits on furniture herself), for 2 s: her pose reset to standing.
     */
    private void watchStrayPose() {
        String state = String.valueOf(getCurrentStateName());
        boolean onBed = isOnBed() || state.equals("PlayerOnBedState");
        boolean stray = (onBed && care.lyingBed() == null) || isSittingOnFurniture();
        if (!stray || down.active() || down.rising() || getVehicle() != null) {
            strayPoseSeconds = 0;
            return;
        }
        if ((strayPoseSeconds += frameSeconds()) < STRAY_POSE_SECONDS) return;
        strayPoseSeconds = 0;
        System.out.println("[LLMNPC] stray pose (" + state + ", on a bed " + isOnBed() + ", on furniture "
            + isSittingOnFurniture() + "): " + resetPose());
    }

    /**
     * Her body back to standing, whatever pose an action left behind: off the bed and the furniture, up from the
     * floor unless she is asleep there, her state idle, her animation set up again. For any stuck pose, not one
     * action's: the bed's and the sitting variables are the ones that outlive their action.
     */
    public String resetPose() {
        Object stopped = null;
        try {
            if (isOnBed()) setOnBed(false);
            setVariable("OnBedStarted", false);
            clearVariable("OnBedAnim");
            if (isSittingOnFurniture()) setSitOnFurnitureObject(null);
            if (isSitOnGround() && !care.asleep()) setSitOnGround(false);
            String state = String.valueOf(getCurrentStateName());
            if (!state.equals("IdleState") && !state.equals("PlayerMovementState") && !care.asleep()) {
                changeState(IdleState.instance());
            }
            // The animation's own state machine back to its start too: left alone it stayed "on the bed" with her
            // logic already standing (2026-12-15 test).
            var context = getActionContext();
            if (context != null && !care.asleep() && !"idle".equals(context.getCurrentStateName())) {
                context.setDefaultState();
            }
        } catch (RuntimeException e) {
            stopped = e;
        }
        return rebuildAnimation() + (stopped == null ? "" : " (" + stopped + ")");
    }

    /**
     * Her animation set up again, as the game does for everyone when its animation files change: the animator's
     * set fetched anew, its layers cleared, and its state put back to what her action context says she is doing.
     * A body left with no animation state (a failed climb onto a bed, her animation files reloaded mid-game) walked
     * on the spot and ate in one frozen pose until the save was loaded again (2026-12-14).
     */
    public String rebuildAnimation() {
        zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator animator = getAdvancedAnimator();
        if (animator == null) return "no animator";
        animator.OnAnimDataChanged(false);
        var context = getActionContext();
        if (context != null && context.getCurrentState() != null) {
            animator.setState(context.getCurrentStateName(),
                context.getChildStates(zombie.characters.action.ActionState::getName));
        }
        return animDebug();
    }

    /**
     * Her animation states, root layer first, then the sub layers, and the walk's deferred movement this frame: for
     * tests (2026-12-14: walking on the spot in plain view, her movement state on and her animation idle).
     */
    public String animDebug() {
        StringBuilder out = new StringBuilder();
        zombie.core.skinnedmodel.advancedanimation.AdvancedAnimator animator = getAdvancedAnimator();
        if (animator == null) return "no animator";
        out.append("root=").append(animator.getCurrentStateName());
        for (int i = 0; i < animator.getSubLayerCount(); i++) {
            out.append(" sub").append(i).append('=').append(animator.getSubLayerAt(i).getCurrentStateName());
        }
        out.append(" ai=").append(getCurrentStateName());
        zombie.iso.Vector2 moved = new zombie.iso.Vector2();
        getDeferredMovement(moved);
        out.append(String.format(" deferred=%.4f,%.4f", moved.x, moved.y));
        return out.toString();
    }

    public String moveDebug() {
        return "loot=" + (looting ? lootPhase : "-") + " walking=" + walking + " retry=" + retryIn + " " + String.format("aim=%s strafe=%.2f,%.2f moved=%s state=%s dir=%.2f,%.2f started=%s anim=%s "
                + "backing=%s path=%s unstuck=%d lone=%s seen8=%d defending=%s "
                + "act=%s shoveAnim=%s stompAnim=%s doShove=%s floor=%s emptySwipe=%d "
                + "routes=%d routeFails=%d spot=%s shots=%d ammo=%d hits=%d aiming=%d hold=%s chambered=%s "
                + "recoil=%.1f facing=%.0f model=%.0f twist=%.0f shoulder=%.0f toTarget=%.0f turning=%s "
                + "asked=%.0f branch=%s jammed=%s spare=%d reloading=%s",
            vars.aiming, vars.strafeX, vars.strafeY, vars.justMoved, getCurrentStateName(),
            getForwardDirection().x, getForwardDirection().y, isAttackStarted(),
            isPerformingAttackAnimation(), backing, getPath2() != null, swingsUnstuck, loneTarget,
            zombiesWithin(GUARD_TILES), defending, actionStates(), isPerformingShoveAnimation(),
            isPerformingStompAnimation(), isDoShove(), isAimAtFloor(), emptySwipesCleared,
            routeRequests, routeFailures, spotFor != null, shotsFired,
            getPrimaryHandItem() instanceof HandWeapon w && w.isAimedFirearm() ? w.getCurrentAmmoCount() : -1,
            gunHits, getPerkLevel(PerkFactory.Perks.Aiming), holdReason,
            gunInHands() != null && gunInHands().isRoundChambered(), getRecoilDelay(), getDirectionAngle(),
            getAnimAngle(), getTwist(), getShoulderTwist(), lookTarget == null ? 999.0 : Math.toDegrees(Math.atan2(lookTarget.getY() - getY(),
                lookTarget.getX() - getX())), isTurning(), facingAsked, fightBranch,
            gunInHands() != null && gunInHands().isJammed(), gunInHands() == null ? -1 : spareRounds(gunInHands()),
            reloading);
    }

    // Tests: her fight frame by frame (2026-11-28, the flicker with two zombies close together).
    private final java.util.ArrayDeque<String> fightFrames = new java.util.ArrayDeque<>();
    private volatile boolean fightTraceOn = false;
    private long fightFrameN = 0;

    public void traceFights(boolean on) {
        fightTraceOn = on;
        synchronized (fightFrames) { fightFrames.clear(); }
    }

    public String fightTrace() {
        synchronized (fightFrames) { return String.join("\n", fightFrames); }
    }

    private void traceFight() {
        if (!fightTraceOn) return;
        String line = String.format("%d %s look=%s face=%.0f model=%.0f walk=%s back=%s aim=%s lone=%s sticky=%s state=%s",
            fightFrameN++, fightBranch, lookTarget == null ? "-" : Integer.toHexString(System.identityHashCode(lookTarget) & 0xffff),
            getDirectionAngle(), getAnimAngle(), walking, backing, vars.aiming, loneTarget,
            stickyStanding == null ? "-" : Integer.toHexString(System.identityHashCode(stickyStanding) & 0xffff), actionStates());
        synchronized (fightFrames) {
            fightFrames.addLast(line);
            while (fightFrames.size() > 6000) fightFrames.removeFirst();
        }
    }

    /** The engine's animation state and its sub-states, e.g. "aim>melee". */
    private String actionStates() {
        StringBuilder out = new StringBuilder(String.valueOf(getActionContext().getCurrentStateName()));
        for (Object child : childStates(getActionContext())) {
            out.append('>').append(((zombie.characters.action.ActionState) child).getName());
        }
        return out.toString();
    }

    // 42.21 has a public getChildStates(); 42.22 made it private and added visitChildStates(visitor).
    // Found at run time, so one jar runs on both.
    private static java.lang.reflect.Method childStatesMethod;
    private static boolean childStatesVisits;

    @SuppressWarnings("unchecked")
    static java.util.List<Object> childStates(zombie.characters.action.ActionContext context) {
        java.util.List<Object> out = new java.util.ArrayList<>();
        try {
            if (childStatesMethod == null) {
                try {
                    childStatesMethod = context.getClass().getMethod("visitChildStates", java.util.function.Consumer.class);
                    childStatesVisits = true;
                } catch (NoSuchMethodException exc) {
                    childStatesMethod = context.getClass().getMethod("getChildStates");
                    childStatesVisits = false;
                }
            }
            if (childStatesVisits) {
                childStatesMethod.invoke(context, (java.util.function.Consumer<Object>) out::add);
            } else {
                out.addAll((java.util.Collection<Object>) childStatesMethod.invoke(context));
            }
        } catch (ReflectiveOperationException | RuntimeException exc) {
            // no sub-states shown
        }
        return out;
    }

    private IsoZombie nearestStanding(float range) {
        IsoZombie nearest = null;
        float best = range;
        boolean stickyStill = false;
        for (IsoMovingObject seen : spottedList) {
            // One she could not get to is skipped for a while, unless it is within her swing.
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && !zombie.isProne()
                    && (zombie != ignoredTarget || DistTo(zombie) <= onHerTiles())
                    && sameFloor(zombie) && DistTo(zombie) <= range && ruleAllows(zombie)) {
                stickyStill |= zombie == stickyStanding;
                if (DistTo(zombie) <= best) {
                    nearest = zombie;
                    best = DistTo(zombie);
                }
            }
        }
        // Two at about the same distance swapped places as "nearest" frame by frame, and she
        // turned from one to the other while backing off: the jitter the author saw with two zombies
        // (2026-11-08). She keeps the one she had unless another is clearly nearer.
        if (stickyStill && nearest != stickyStanding && DistTo(stickyStanding) <= best + STICKY_TARGET_TILES) {
            nearest = stickyStanding;
        }
        if (nearest != null) {
            stickyStanding = nearest;   // a short-range check finding none keeps the one she watches
        }
        return nearest;
    }

    /**
     * One zombie at a time, the author's rule. Every swing leaves her open for a moment after it
     * lands; a second zombie close behind the first gets her in that moment. So:
     * when the nearest standing zombie is well ahead of the next one, she goes to it and
     * swings; when they are bunched, she walks backwards away from the group, facing it,
     * until one drifts ahead. Her feet keep moving except while she swings.
     */
    private void kite(IsoZombie standing) {
        float gap = DistTo(standing);
        lastResult = fightResult();
        // Bat up once one is close, as the player held it: a swing from aim comes out at once.
        // Raised at 4 tiles, lowered only past 6: a zombie hovering at the line flicked her
        // between two walks, which showed as jitter (2026-11-03).
        // Walking up to one, she walks normally and raises the bat just before swing range;
        // aiming from further off turned a bent route into sideways shuffling (jitter, the author).
        float raiseAt = walking && !backing ? swingStartTiles() + APPROACH_RAISE_EXTRA_TILES : AWARE_TILES;
        aimRaised = gap <= raiseAt || backing || (aimRaised && gap <= raiseAt + AIM_LOWER_EXTRA_TILES);
        vars.aiming = aimRaised;
        boolean swinging = isAttackStarted() || isPerformingAttackAnimation()
            || isCurrentState(SwipeStatePlayer.instance());
        if (swinging) {
            if (chargeTarget != null) {
                chargeSwinging = true;   // counted once it is over (steerCharge)
            }
            // Walking backwards she keeps her feet going through the swing, as the player
            // does: the engine plays the swing over the walking-backwards legs.
            // Any other walk stops, so she does not carry herself into the zombie.
            if (walking && !backing) {
                stopPath(fightResult());
            }
            return;
        }
        // Walking a route with the bat down, the route turns her: turning her to the zombie
        // as well fought it every frame round furniture, the violent jitter the author saw.
        if (aimRaised || !walking) {
            face(standing);
        }
        // A zombie that stays on her however she backs means backing is not working.
        caughtSeconds = gap < CAUGHT_TILES ? caughtSeconds + frameSeconds() : 0;
        IsoZombie next = secondStanding(standing, ENGAGE_TILES + LONE_LEAD_TILES);
        float lead = next == null ? Float.MAX_VALUE : DistTo(next) - gap;
        // Hysteresis, so she does not flick between closing in and backing off.
        loneTarget = lead >= (loneTarget ? BUNCHED_LEAD_TILES : LONE_LEAD_TILES);
        if (gunInHands() != null) {
            // With a gun the bat's rhythm does not apply. Close up, steerFight runs her clear;
            // here she shoves one right on her or when she cannot run, and otherwise goes to
            // one beyond her gun's range (ordered) or holds facing it (defending). Backing off
            // from a far one walked her away from it for a whole scene.
            // Out of range she holds and lets them come: walking up to them was throwing away
            // the room she had just run for. Ordered to fight, she closes only on ones
            // too far off to be coming at all.
            stallSeconds = 0;
            if (gap <= GUN_MIN_TILES) {
                swingAt(standing);
            } else if ((!defending || fightStance == 2) && gap > GUN_HOLD_TILES) {
                approach(standing);
            } else if (sharedSeen.contains(standing)) {
                // Known only from the player's view: go until she sees it herself.
                fightBranch = "toSight";
                approach(standing);
            } else if (gap > fireRange(standing) && standingStill(standing, gap)) {
                // Held for, it stays out of range (idle, or the one she ran from, now behind
                // her): she goes to it until it is in range, or she would wait on it forever.
                fightBranch = "toRange";
                approach(standing);
            } else {
                if (walking) {
                    stopPath(fightResult());
                }
                vars.aiming = aimRaised = true;
                face(standing);
            }
            return;
        }
        if (steerCharge(standing)) {
            return;
        }
        if (mustStepIn(standing) && (loneTarget || standing.getTarget() == null && (next == null || next.getTarget() == null))) {
            stallSeconds = 0;
            if (gap > reach() - STEP_IN_TILES) {
                approach(standing);
            } else {
                if (walking) {
                    stopPath(fightResult());
                }
                swingAt(standing);
            }
            return;
        }
        if (loneTarget) {
            stallSeconds = 0;
            // The player's rhythm: swing as it walks in, step back, swing again. Swinging
            // over and over at arm's length kept her rooted, so after a swing she steps
            // back, unless it is right on her and not reeling, when hitting is all that is left.
            boolean reeling = standing.isStaggerBack() || standing.isKnockedDown();
            if (gap < tooCloseTiles() && !(gap < onHerTiles() && !reeling)) {
                if ((backing && walking) || backAwayFrom(standing)) {
                    return;
                }
                swingAt(standing);           // boxed in: she fights where she stands
                return;
            }
            // A zombie walking in meets the swing; one reeling back does not, so wait for reach.
            if (gap <= (reeling ? reach() : swingStartTiles())) {
                if (walking && !backing) {
                    stopPath(fightResult());   // closing in: stop, or she walks into it
                }
                swingAt(standing);           // backing: the swing goes over her moving feet
            } else if (backing) {
                if (!defending || gap <= huntTiles()) {
                    approach(standing);      // far enough back: go and take it, still moving
                } else {
                    stopPath(fightResult());
                }
            } else if (!defending || gap <= huntTiles()) {
                approach(standing);          // use the opening: go and take this one
            } else if (walking) {
                stopPath(fightResult());
            }
            return;
        }
        // A group that has stopped coming: backing off from it only makes her shuffle.
        // Defending, she holds and watches; ordered to fight, she closes to draw them.
        // Watch the front zombie itself: the front changes as she shifts, which is not them moving.
        if (standing != stallTarget) {
            stallTarget = standing;
            stallX = standing.getX();
            stallY = standing.getY();
        } else if (Math.hypot(standing.getX() - stallX, standing.getY() - stallY) > STALL_MOVE_TILES) {
            stallX = standing.getX();
            stallY = standing.getY();
            stallSeconds = 0;
        } else {
            stallSeconds += frameSeconds();
        }
        // Only for so long: with nothing to end it she stood there bat up for minutes, her order forgotten, before
        // three that had not noticed her (2026-12-26). After that she goes and takes the front one, as when ordered.
        if (stallSeconds >= STALL_SECONDS && stallSeconds < STALL_SECONDS + STALL_WATCH_SECONDS && defending && fightStance != 2) {
            if (walking) {
                stopPath(fightResult());     // they are not coming: hold and watch
            }
            return;
        }
        if (stallSeconds >= STALL_SECONDS) {
            // Ordered to fight a group that will not come: close in. Drawn to about 2.5
            // tiles and still they do not move, so she goes and takes the front one.
            boolean drawn = stallSeconds >= STALL_SECONDS * 2;
            // A zombie standing still does not walk into the swing: step in to real reach.
            if (gap > (drawn ? reach() - 0.1f : DRAW_TILES)) {
                approach(standing);
            } else {
                if (walking && !backing) {
                    stopPath(fightResult());
                }
                if (drawn) {
                    swingAt(standing);
                }
            }
            return;
        }
        // Just out of a group's reach, having backed off from it: she holds there facing them, bat up, and lets them
        // come. With no slack she backed out past ENGAGE_TILES, walked straight back in (or stopped), was inside it
        // again and backed off again, eight times a second, turning half round each time: the flicker the author saw with
        // zombies close together (2026-11-28, recorded: 380 flips in one 10-zombie fight).
        if (gap > ENGAGE_TILES && gap <= ENGAGE_TILES + BUNCH_HOLD_SLACK_TILES) {
            if (backing && walking) {
                return;                      // let the step back finish
            }
            if (walking) {
                stopPath(fightResult());
            }
            vars.aiming = aimRaised = true;
            face(standing);
            return;
        }
        // Bunched and still far off: ordered to fight, she goes to meet it; defending, she waits.
        if (gap > ENGAGE_TILES) {
            if (!defending || gap <= huntTiles()) {
                approach(standing);
            } else if (walking) {
                stopPath(fightResult());
            }
            return;
        }
        // The front one walking into her bat: hit it as it comes, then keep backing.
        // It reaches her whether she swings or not; the swing knocks it back.
        if (gap <= swingBackingTiles()) {
            if (walking && !backing) {
                stopPath(fightResult());
            }
            if (!(backing && walking)) {
                backAwayFrom(standing);      // swing and step back together, not one then the other
            }
            swingAt(standing);
            return;
        }
        if (backing && walking && (getPath2() == null || remainingPathTiles() > BACK_CHAIN_TILES)) {
            return;                          // still walking the last way back
        }
        // Nearly at the end of one way back and still bunched: the next one starts before
        // this one ends, so she keeps walking instead of pausing between them.
        if (backAwayFrom(standing)) {
            return;
        }
        if (gap <= swingStartTiles()) {
            swingAt(standing);               // boxed in: she fights where she stands
        }
    }

    /**
     * Patience: backing off a bunch for PATIENCE_SECONDS, she goes once at the nearest one and
     * fights it, then her usual fighting goes on (2026-11-13: a long line took her too long).
     * The charge ends when it is down, after CHARGE_SWINGS swings, after CHARGE_MOST_SECONDS, or at
     * once when more come close than when it began. True while the charge steers her.
     */
    private boolean steerCharge(IsoZombie standing) {
        if (chargeTarget == null) {
            if (backing && walking) {
                backedSeconds += frameSeconds();
            } else {
                backedSeconds = Math.max(0, backedSeconds - frameSeconds() * 0.5f);
            }
            if (backedSeconds < patienceSeconds || defending && orderHoldSeconds > 0) {
                return false;
            }
            chargeTarget = standing;
            chargeSeconds = 0;
            chargeSwings = 0;
            chargeSwinging = false;
            chargeCrowd = standingNear(ENGAGE_TILES);
            System.out.println(String.format(java.util.Locale.ROOT,
                "[LLMNPC] patience: backed off %.1f s, going at the nearest (%.1f tiles, %d near)",
                backedSeconds, DistTo(standing), chargeCrowd));
        }
        if (chargeSwinging) {
            chargeSwinging = false;      // the last swing is over (kite returns early while one plays)
            chargeSwings++;
        }
        chargeSeconds += frameSeconds();
        String over = chargeTarget.isDead() || chargeTarget.isProne() || chargeTarget.isKnockedDown() ? "down"
            : chargeSwings >= CHARGE_SWINGS ? "swung"
            : chargeSeconds >= CHARGE_MOST_SECONDS ? "timed out"
            : standingNear(ENGAGE_TILES) > chargeCrowd ? "more came"
            : !sameFloor(chargeTarget) ? "gone" : null;
        if (over != null) {
            System.out.println("[LLMNPC] patience: charge over (" + over + ")");
            endCharge(true);
            return false;
        }
        IsoZombie target = chargeTarget;
        float gap = DistTo(target);
        vars.aiming = aimRaised = true;
        if (gap <= swingStartTiles()) {
            if (walking) {
                stopPath(fightResult());
            }
            face(target);
            swingAt(target);
        } else {
            if (backing) {
                stopPath(fightResult());
            }
            approach(target);
        }
        return true;
    }

    private void endCharge(boolean done) {
        if (chargeTarget != null && done) {
            backedSeconds = 0;
        }
        chargeTarget = null;
        chargeSwinging = false;
    }

    private int standingNear(float range) {
        int count = 0;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && !zombie.isDead() && !zombie.isProne()
                    && sameFloor(zombie) && DistTo(zombie) <= range && !behindWalls(zombie)) {
                count++;
            }
        }
        return count;
    }

    /** The nearest standing zombie other than {@code first}, within range of her. */
    private IsoZombie secondStanding(IsoZombie first, float range) {
        IsoZombie nearest = null;
        float best = range;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie zombie && zombie != first && !zombie.isDead() && !zombie.isProne()
                    && sameFloor(zombie) && DistTo(zombie) <= best && !behindWalls(zombie)) {
                nearest = zombie;
                best = DistTo(zombie);
            }
        }
        return nearest;
    }

    /** Walks to the zombie, asking for a new path only when it has moved off the old one's end. */
    /** Out of range and not closing in for a while; once she is going to it, she keeps going. */
    private boolean standingStill(IsoZombie target, float gap) {
        if (target != holdTarget) {
            holdTarget = target;
            holdGap = gap;
            holdSeconds = 0;
        }
        if (approachTarget == target && walking && !backing) {
            return true;
        }
        if (gap < holdGap - STILL_PROGRESS_TILES) {
            holdGap = gap;
            holdSeconds = 0;
        }
        return (holdSeconds += frameSeconds()) >= STILL_HOLD_SECONDS;
    }

    private void approach(IsoZombie target) {
        approachTarget = target;
        if (spotFor == target && walking && !backing) {
            return;                          // on her way to a spot beside it, within reach
        }
        PathFindBehavior2 path = getPathFindBehavior2();
        float dx = path.getTargetX() - target.getX();
        float dy = path.getTargetY() - target.getY();
        if (walking && !backing && dx * dx + dy * dy < REPATH_TILES * REPATH_TILES) {
            return;
        }
        if (!walking || backing) {
            backing = false;   // from backing off straight into closing in, without a stop between
            startPath();
            lastResult = fightResult();
        }
        routeRequests++;
        path.pathToLocationF(target.getX(), target.getY(), target.getZ());
    }

    private IsoZombie missedStill;    // it stood still and her swing did not reach it: from here she steps in to real reach
    private float missedX;
    private float missedY;

    /** Whether her last swing at this one fell short and it still stands there: it will not walk into the next one either. */
    private boolean mustStepIn(IsoZombie zombie) {
        if (zombie != missedStill) return false;
        if (!zombie.isDead() && !zombie.isProne()
                && Math.hypot(zombie.getX() - missedX, zombie.getY() - missedY) < WHIFF_STILL_TILES) return true;
        missedStill = null;
        return false;
    }

    /**
     * After a swing: a zombie that neither lost health nor moved was not reached, furniture
     * in the way. Two of those in a row and she tries another spot or leaves it, instead of
     * swinging at air from the same place (the author, room test).
     */
    private void checkWhiff() {
        IsoZombie target = swingTarget;
        swingTarget = null;
        boolean landed = target.isDead() || target.getHealth() < swingTargetHealth - 0.0001f;
        if (target == aimTarget && landed) {
            gunHits++;                       // for tests: shots that landed
        }
        if (!swingWasShove && shotChance >= 0) {
            System.out.println(String.format(java.util.Locale.ROOT, "[LLMNPC] shot result: %s chance=%.0f waited=%.1f damage=%.2f",
                landed ? "hit" : "miss", shotChance, shotWaited, target.isDead() ? swingTargetHealth : swingTargetHealth - target.getHealth()));
            shotChance = -1;
        }
        boolean still = Math.hypot(target.getX() - swingTargetX, target.getY() - swingTargetY) < WHIFF_STILL_TILES;
        // The swing starts early, for a zombie walking into it. One that stands still (it has not noticed her, or
        // cannot come) was swung at from just out of reach over and over, for minutes (2026-12-26).
        boolean fellShort = still && !landed && !swingWasShove && !target.isProne() && gunInHands() == null;
        if (fellShort) {
            missedStill = target;
            missedX = target.getX();
            missedY = target.getY();
        } else if (target == missedStill) {
            missedStill = null;
        }
        if (spotFor != target && !(fellShort && DistTo(target) <= reach())) {
            whiffs = 0;                      // only after a failed route, or missing a still one from within reach
            return;
        }
        if (target.isDead() || swingWasShove || !still || target.getHealth() < swingTargetHealth - 0.0001f) {
            whiffs = 0;
            return;
        }
        if (++whiffs < WHIFFS_TO_MOVE) {
            swingTarget = target;            // keep counting against the same one
            return;
        }
        whiffs = 0;
        System.out.println("[LLMNPC] " + WHIFFS_TO_MOVE + " swings missed a zombie that is not moving, at "
            + (int) target.getX() + "," + (int) target.getY());
        if (walking) {
            stopPath(fightResult());
        }
        if (headToReachSpot(target)) {
            approachTarget = target;
            return;
        }
        System.out.println("[LLMNPC] no spot reaches it; leaving it for now");
        ignore(target);
        spotFor = null;
    }

    /**
     * Walks to an open square beside the zombie and within her weapon's reach, nearest
     * first, one not yet tried for this zombie. False when none is left.
     */
    private boolean headToReachSpot(IsoZombie zombie) {
        if (spotFor != zombie) {
            spotFor = zombie;
            spotsTried = 0;
        }
        IsoGridSquare own = zombie.getCurrentSquare();
        ArrayList<IsoGridSquare> spots = new ArrayList<>();
        int zx = (int) zombie.getX();
        int zy = (int) zombie.getY();
        for (int x = zx - 2; x <= zx + 2; x++) {
            for (int y = zy - 2; y <= zy + 2; y++) {
                IsoGridSquare sq = getCell().getGridSquare(x, y, (int) getZ());
                if (sq == null || sq == own || !sq.isFree(false)) {
                    continue;
                }
                float d = (float) Math.hypot(x + 0.5f - zombie.getX(), y + 0.5f - zombie.getY());
                if (d <= reach() - REACH_SPOT_MARGIN && d >= minReach()) {
                    spots.add(sq);
                }
            }
        }
        spots.sort((a, b) -> Double.compare(Math.hypot(a.getX() + 0.5f - getX(), a.getY() + 0.5f - getY()),
            Math.hypot(b.getX() + 0.5f - getX(), b.getY() + 0.5f - getY())));
        if (spotsTried >= Math.min(spots.size(), MAX_REACH_SPOTS)) {
            return false;
        }
        IsoGridSquare spot = spots.get(spotsTried++);
        System.out.println("[LLMNPC] reach spot " + spotsTried + "/" + spots.size() + " at " + spot.getX() + ","
            + spot.getY() + " for a zombie at " + (int) zombie.getX() + "," + (int) zombie.getY());
        startPath();
        lastResult = fightResult();
        getPathFindBehavior2().pathToLocationF(spot.getX() + 0.5f, spot.getY() + 0.5f, getZ());
        return true;
    }

    /** Turns her to the target only when it has moved off her line, so the turn animation can settle. */
    private void face(IsoMovingObject target) {
        lookTarget = target;
        float dx = target.getX() - getX();
        float dy = target.getY() - getY();
        float len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len < 0.01f) {
            return;
        }
        Vector2 forward = getForwardDirection();
        if ((forward.x * dx + forward.y * dy) / len < FACE_TOLERANCE_COS) {
            setForwardDirection(dx, dy);
            facingAsked = getDirectionAngle();
        }
    }

    /**
     * Walks backwards while facing the zombie, as a player does holding aim. The engine's
     * path follower never turns an aiming character, so aiming plus a short path behind
     * her is the engine's own way to back off. If the way behind is blocked, she steps
     * aside instead; boxed in, she stands and fights.
     */
    private boolean backAwayFrom(IsoZombie zombie) {
        if (boxedSeconds > 0) {
            return false;                    // she just found there is no way back: fight
        }
        // Away from the middle of the group, not just the nearest, so she backs out of it.
        float cx = 0, cy = 0;
        int n = 0;
        for (IsoMovingObject seen : spottedList) {
            if (seen instanceof IsoZombie z && !z.isDead() && !z.isProne() && sameFloor(z)
                    && DistTo(z) <= ENGAGE_TILES) {
                cx += z.getX();
                cy += z.getY();
                n++;
            }
        }
        if (n == 0) {
            cx = zombie.getX();
            cy = zombie.getY();
        } else {
            cx /= n;
            cy /= n;
        }
        double away = Math.atan2(getY() - cy, getX() - cx);
        // Score sixteen ways back: open floor ahead (so she does not back into a corner, as
        // she did indoors), and how directly it leads away. Behind her, a way that just
        // failed is tried last.
        double bestScore = -Double.MAX_VALUE;
        double bestAngle = Double.NaN;
        float bestOpen = 0;
        for (int i = 0; i < 16; i++) {
            double angle = away + i * Math.PI / 8;
            double awayness = Math.cos(angle - away);
            if (awayness < BACK_MIN_AWAYNESS) {
                continue;                    // never towards them
            }
            float dx = (float) Math.cos(angle);
            float dy = (float) Math.sin(angle);
            int open = openTiles(dx, dy, BACK_LOOK_TILES);
            if (open < BACK_MIN_OPEN_TILES) {
                continue;
            }
            double score = open + BACK_AWAY_WEIGHT * awayness - (i == lastBackIndex && backFailures > 0 ? 3 : 0);
            if (score > bestScore) {
                bestScore = score;
                bestAngle = angle;
                bestOpen = open;
                lastBackIndexCandidate = i;
            }
        }
        if (!Double.isNaN(bestAngle)) {
            lastBackIndex = lastBackIndexCandidate;
            float reach = Math.min(BACK_OFF_TILES, bestOpen);
            float tx = getX() + (float) Math.cos(bestAngle) * reach;
            float ty = getY() + (float) Math.sin(bestAngle) * reach;
            startPath();
            lastResult = fightResult();
            backing = true;
            backCheckX = getX();
            backCheckY = getY();
            backCheckSeconds = 0;
            vars.aiming = true;
            getPathFindBehavior2().pathToLocationF(tx, ty, getZ());
            return true;
        }
        return false;
    }

    /** How many tiles straight ahead this way are open and not walled off, up to a limit. */
    private int openTiles(float dx, float dy, int limit) {
        IsoGridSquare from = getCurrentSquare();
        int open = 0;
        for (int step = 1; step <= limit && from != null; step++) {
            IsoGridSquare next = getCell().getGridSquare((int) (getX() + dx * step), (int) (getY() + dy * step),
                (int) getZ());
            if (next == null || !next.isFree(false) || (next != from && from.isBlockedTo(next))) {
                break;
            }
            open = step;
            from = next;
        }
        return open;
    }

    /** Checked every short while: has walking backwards actually moved her? */
    private boolean backingGoesNowhere() {
        if ((backCheckSeconds += frameSeconds()) < BACK_CHECK_SECONDS) {
            return false;
        }
        boolean stuck = Math.hypot(getX() - backCheckX, getY() - backCheckY) < BACK_MIN_PROGRESS_TILES;
        backCheckX = getX();
        backCheckY = getY();
        backCheckSeconds = 0;
        return stuck;
    }

    /** Sets the walking-backwards animation's direction from the way the path goes, in her own frame. */
    private void steerBackingAnimation(PathFindBehavior2 path) {
        float wx = path.getTargetX() - getX();
        float wy = path.getTargetY() - getY();
        if (wx == 0.0f && wy == 0.0f) {
            return;
        }
        Vector2 local = new Vector2(wx, -wy);
        local.normalize();
        local.rotate(getAnimationPlayer().getRenderedAngle());
        vars.aiming = true;
        vars.running = false;
        vars.strafeX = local.x;
        vars.strafeY = local.y;
    }

    /**
     * The engine only clears "attack started" when the swing animation runs. If that
     * never happens the flag stays on for good and she can neither swing nor move,
     * so a swing that has not begun within a second is dropped.
     */
    private void unstickSwing() {
        if (isAttackStarted() && !isPerformingAttackAnimation() && !isCurrentState(SwipeStatePlayer.instance())) {
            if ((swingStuckSeconds += frameSeconds()) >= SWING_STUCK_SECONDS) {
                clearHandToHandAttack();
                vars.initiateAttack = false;
                swingStuckSeconds = 0;
                swingsUnstuck++;
            }
        } else {
            swingStuckSeconds = 0;
        }
        boolean swingingNow = isAttackStarted() || isPerformingAttackAnimation()
            || isCurrentState(SwipeStatePlayer.instance());
        if (wasSwinging && !swingingNow && swingTarget != null) {
            checkWhiff();
        }
        wasSwinging = swingingNow;
        // Also seen indoors: the swing state held with no swing, shove or stomp playing,
        // and her standing frozen beside the zombie for seconds. Drop it and say what it was.
        boolean emptySwipe = isCurrentState(SwipeStatePlayer.instance()) && !isPerformingAttackAnimation()
            && !isPerformingShoveAnimation() && !isPerformingStompAnimation();
        if (emptySwipe && (emptySwipeSeconds += frameSeconds()) >= EMPTY_SWIPE_SECONDS) {
            System.out.println("[LLMNPC] empty swing state cleared: act=" + actionStates() + " doShove="
                + isDoShove() + " floor=" + isAimAtFloor() + " started=" + isAttackStarted()
                + " initiate=" + isInitiateAttack() + " attackType=" + getAttackType());
            clearHandToHandAttack();
            setDoShove(false);
            vars.initiateAttack = false;
            emptySwipeSeconds = 0;
            emptySwipesCleared++;
        } else if (!emptySwipe) {
            emptySwipeSeconds = 0;
        }
    }

    /** A downed zombie can be out of her swing, pinned by a dog, say. It must not hold her here. */
    private void giveUpOnUnhurtDownedTarget(IsoZombie target) {
        if (target != lastTarget || target.getHealth() != lastTargetHealth || !target.isProne()) {
            lastTarget = target;
            lastTargetHealth = target.getHealth();
            noDamageSeconds = 0;
        } else if ((noDamageSeconds += frameSeconds()) >= NO_DAMAGE_GIVE_UP_SECONDS) {
            ignore(target);
            noDamageSeconds = 0;
        }
    }

    private String fightResult() {
        return defending ? "defending" : "fighting";
    }

    private void swingAt(IsoZombie target) {
        if (isAttackStarted() || isPerformingAttackAnimation() || isCurrentState(SwipeStatePlayer.instance())
                || isCurrentState(PlayerHitReactionState.instance())) {
            return;
        }
        if (isSitOnGround()) {
            setSitOnGround(false);
        }
        float dx = target.getX() - getX();
        float dy = target.getY() - getY();
        if (dx != 0.0f || dy != 0.0f) {
            setForwardDirection(dx, dy);
        }
        // A bat swing, never a left-over shove; but with a gun in hand, up close, a shove:
        // the melee rules firing a pistol point-blank emptied it in six seconds.
        setDoShove(gunInHands() != null);
        AttemptAttack(0.0f);
        if (isAttackStarted()) {
            if (target != swingTarget) {
                whiffs = 0;
            }
            swingTarget = target;
            swingTargetHealth = target.getHealth();
            swingTargetX = target.getX();
            swingTargetY = target.getY();
            swingWasShove = isDoShove();
        }
        vars.initiateAttack = isInitiateAttack();  // the engine copies this over every update
        // The engine picks a foot attack when something stands too close to swing, and a foot only
        // reaches a downed zombie from right beside it.
        stompNeeded = target.isProne() && isDoShove();
    }

    private void steerFollow() {
        if (followTarget == null) {
            steerPatrol();
            return;
        }
        if (regroupSeconds > 0 && DistTo(followTarget) < REGROUP_LEAVE_TILES) {
            regroupSeconds -= frameSeconds();
            if (walking) {
                stopPath("following");
            }
            return;
        }
        regroupSeconds = 0;
        boolean otherFloor = Math.abs(followTarget.getZ() - getZ()) >= 0.9f;
        if (!otherFloor && ladder == null) {
            laddersTried.clear();
        } else if (ladder != null || (otherFloor && failures >= 2 && startLadder())) {
            steerLadder();
            return;
        }
        if (!otherFloor && failures >= 2 && startWindowFollow()) {
            return;
        }
        // On another floor he is never "close" however near he stands above or below: she must find the
        // way (stairs, else a ladder after two failed paths). Seen 2026-11-14: right below him, she waited.
        float gap = otherFloor ? Math.max(DistTo(followTarget), FOLLOW_START_TILES) : DistTo(followTarget);
        if (walking && gap <= FOLLOW_STOP_TILES) {
            stopPath("following");
        } else if (!walking && gap >= FOLLOW_START_TILES && retryIn <= 0) {
            startPath();
            requestFollowPath();
        } else if (walking && (repathIn -= frameSeconds()) <= 0) {
            refreshFollowPath();
        }
        // Two thresholds, so she does not flip between gaits at one distance.
        if (gap >= FOLLOW_RUN_START_TILES) {
            catchingUp = true;
        } else if (gap <= FOLLOW_RUN_STOP_TILES) {
            catchingUp = false;
        }
        vars.running = walking && (wantRun || catchingUp);
    }

    /** The ladder that takes her toward the player's floor, nearest the line from her to him; false when none. */
    private boolean startLadder() {
        if (followTarget == null) return false;
        return startLadderTo(followTarget.getX(), followTarget.getY(), followTarget.getZ(), false);
    }

    /** The ladder toward (x, y, z) on another floor, nearest the line from her to it; false when none. */
    private boolean startLadderTo(float toX, float toY, float toZ, boolean forWalk) {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) return false;
        boolean down = toZ < getZ();
        IsoObject best = null;
        IsoGridSquare bestSquare = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -LADDER_SEARCH_TILES; dx <= LADDER_SEARCH_TILES; dx++) {
            for (int dy = -LADDER_SEARCH_TILES; dy <= LADDER_SEARCH_TILES; dy++) {
                IsoGridSquare square = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (square == null) continue;
                IsoObject found = down ? getClimbLadderDown(square) : getClimbLadder(square);
                if (found == null || laddersTried.contains(found)) continue;
                double score = Math.hypot(dx, dy) + Math.hypot(square.getX() + 0.5 - toX, square.getY() + 0.5 - toY);
                if (score < bestScore) {
                    bestScore = score;
                    best = found;
                    bestSquare = square;
                }
            }
        }
        if (best == null) return false;
        ladder = best;
        ladderFrom = bestSquare;
        ladderDown = down;
        ladderPhase = 0;
        ladderSeconds = 0;
        ladderForWalk = forWalk;
        ladderWalks = 1;
        ladderHeldSeconds = 0;
        edgeTried.clear();
        // Going down, she steps to the ladder's edge of the square first, as vanilla does.
        float x = bestSquare.getX() + 0.5f, y = bestSquare.getY() + 0.5f;
        if (down) {
            var props = best.getProperties();
            y = bestSquare.getY() + 0.7f;
            if (props.has(zombie.core.properties.IsoPropertyType.LADDER_S)) y = bestSquare.getY() + 0.2f;
            else if (props.has(zombie.core.properties.IsoPropertyType.LADDER_E)) { y = bestSquare.getY() + 0.5f; x = bestSquare.getX() + 0.2f; }
            else if (props.has(zombie.core.properties.IsoPropertyType.LADDER_W)) { y = bestSquare.getY() + 0.5f; x = bestSquare.getX() + 0.8f; }
        }
        ladderFromX = x;
        ladderFromY = y;
        ladderStarts = 0;
        System.out.println("[LLMNPC] ladder: going " + (down ? "down" : "up") + " at " + bestSquare.getX() + "," + bestSquare.getY());
        walkToLadder();
        return true;
    }

    private void walkToLadder() {
        startPath();
        lastResult = ladderForWalk ? "walking" : "following";
        getPathFindBehavior2().pathToLocationF(ladderFromX, ladderFromY, ladderFrom.getZ());
    }

    private void steerLadder() {
        if (ladder == null) return;
        ladderSeconds += frameSeconds();
        if (ladderPhase == 3) {
            // Off along the edge for a line on one at the ladder's foot: she shoots what she sees below; with
            // nothing in her sights once she stands, back to the ladder, which looks again from its top.
            ladderSeconds = 0;
            if (shootFromLadderTop()) {
                edgeDwellSeconds = 0;
                if (aimedTooLongFromTop()) endLadder(HELD_AT_TOP);
                return;
            }
            // Still walking: on, unless the way there takes too long (no path onto that part of the roof).
            if (walking && (edgeWalkSeconds += frameSeconds()) < EDGE_WALK_MOST_SECONDS) return;
            // There: a look down before she turns back. Her eyes take a moment at a new spot, and leaving the frame
            // she arrived, she never saw the one she had come for (2026-12-17).
            if (!walking && (edgeDwellSeconds += frameSeconds()) < EDGE_DWELL_SECONDS) return;
            ladderPhase = 0;
            ladderWalks = 1;
            walkToLadder();
            return;
        }
        if (ladderPhase == 0) {
            if (walking) return;            // the path's end or failure moves her on
            ladderPhase = 1;
        }
        if (ladderPhase == 1) {
            IsoGridSquare mine = getCurrentSquare();
            IsoObject here = mine == null ? null : ladderDown ? getClimbLadderDown(mine) : getClimbLadder(mine);
            if (here == ladder) {
                if (ladderDown && waitAtLadderTop()) {
                    ladderSeconds = 0;
                    return;
                }
                ladderStartZ = getZ();
                if (ladderDown) climbDown(); else climb();
                ladderPhase = 2;
                ladderSeconds = 0;
            } else if (ladderWalks < 3) {
                ladderWalks++;              // stopped short (a zombie, a bump): walk to it again
                ladderPhase = 0;
                walkToLadder();
            } else {
                endLadder("not at its foot");
            }
            return;
        }
        if (Math.abs(getZ() - ladderStartZ) >= 0.9f && !isClimbing()) {
            endLadder(null);                // up (or down): follow on from here
        } else if (!isClimbing() && ladderSeconds > LADDER_START_SECONDS && ladderStarts < LADDER_STARTS_MOST) {
            // The climb never began (2026-12-22, the roof ambush: told down while she was still shooting at the
            // ones below, she stood at the top for 20 s and then found "no ladder"): from the top again.
            ladderStarts++;
            ladderPhase = 1;
            ladderSeconds = 0;
        } else if (ladderSeconds > LADDER_CLIMB_MOST_SECONDS) {
            endLadder("the climb did not finish");
        }
    }

    private static final float LADDER_START_SECONDS = 3f;
    private static final int LADDER_STARTS_MOST = 8;
    private int ladderStarts;

    /** How near the foot of a ladder a zombie keeps her at its top. */
    private static final float LADDER_FOOT_TILES = 6.0f;
    private boolean ladderHeld;

    /**
     * About to climb down, she looks over the edge first: with zombies at the foot of the ladder she stays up,
     * and shoots the ones she sees if she has a loaded gun in her hands (2026-12-16, the roof ambush: the fight
     * over, she followed him down the ladder onto two that had come out late, and was hurt). True while she waits.
     */
    private boolean waitAtLadderTop() {
        IsoZombie threat = atLadderFoot();
        if ((threat != null) != ladderHeld) {
            ladderHeld = threat != null;
            System.out.println("[LLMNPC] ladder: " + (ladderHeld ? "zombies at its foot, staying up" : "its foot is clear"));
        }
        if (threat == null) {
            ladderHeldSeconds = 0;
            ladderFollowSeconds = 0;
            edgeTried.clear();
            return false;
        }
        if (shootFromLadderTop()) {
            if (aimedTooLongFromTop()) {
                edgeTried.clear();
                endLadder(HELD_AT_TOP);
            }
            return true;
        }
        // One she cannot see from the top (under the wall): with a gun she steps aside along the edge to the nearest
        // spot with a line on it, then comes back (steerLadder, phase 3). Seen 2026-12-16: she stood at the top for
        // a minute. Each spot once: one that did not give her the shot is not walked to again.
        IsoGridSquare theirs = threat.getCurrentSquare();
        if (loadedGun() != null && !holdFire && theirs != null && (edgeLookIn -= frameSeconds()) <= 0) {
            edgeLookIn = EDGE_LOOK_SECONDS;
            IsoGridSquare mine = getCurrentSquare();
            IsoGridSquare spot = mine == null || edgeTried.size() >= EDGE_SPOTS_MOST ? null
                : lineSpotFor(theirs, mine, EDGE_REACH_TILES, edgeTried);
            if (spot != null) {
                edgeTried.add(spot);
                System.out.println("[LLMNPC] ladder: to " + spot.getX() + "," + spot.getY() + " for a line on the one at its foot");
                ladderPhase = 3;
                edgeWalkSeconds = 0;
                edgeDwellSeconds = 0;
                startPath();
                getPathFindBehavior2().pathToLocationF(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ());
                return true;
            }
        }
        // Told down by this ladder, and they stay where she has no shot at them: the order ends, and she says why.
        // Following him, she just stays up until its foot is clear.
        // (2026-12-22: sent to the ladder itself, a walk order too, with only a bat she stood at its top for good.)
        if ((ladderEndsWalk || ladderForWalk) && (ladderHeldSeconds += frameSeconds()) > LADDER_HELD_MOST_SECONDS) {
            ladderHeldSeconds = 0;
            edgeTried.clear();
            endLadder(HELD_AT_TOP);
        } else if (!(ladderEndsWalk || ladderForWalk)) {
            ladderFollowSeconds += frameSeconds();
        }
        return true;
    }

    private float ladderFollowSeconds;

    /**
     * Following him, she has stood at a ladder's top for a while because zombies she cannot clear stand at its foot
     * (2026-12-22: she waited there without a word). For the bridge, which tells her brain once so she can say so.
     */
    public boolean ladderHeldNow() {
        return ladderHeld && ladder != null;
    }

    public boolean ladderWaitsLong() {
        return ladderHeld && ladder != null && !ladderForWalk && ladderFollowSeconds > LADDER_HELD_MOST_SECONDS;
    }

    private static final String HELD_AT_TOP = "zombies at its foot";
    private int ladderShots;

    /**
     * One below in her sights from the ladder's top: the wait starts over only with a shot really fired. A shot she
     * keeps holding (someone in her line of fire, and no step aside to be had) is no progress: told down by this
     * ladder, the order ends after the same wait as with no line at all (2026-12-17: the wait used to
     * start over each frame she aimed, so the order could stay alive for good). True when that wait is over.
     */
    private boolean aimedTooLongFromTop() {
        if (shotsFired != ladderShots) {
            ladderShots = shotsFired;
            ladderHeldSeconds = 0;
            return false;
        }
        if (!(ladderEndsWalk || ladderForWalk) || (ladderHeldSeconds += frameSeconds()) <= LADDER_HELD_MOST_SECONDS) return false;
        ladderHeldSeconds = 0;
        return true;
    }
    private static final float EDGE_DWELL_SECONDS = 2.5f;
    private float edgeDwellSeconds;
    private static final float LADDER_HELD_MOST_SECONDS = 20.0f;
    private static final float EDGE_WALK_MOST_SECONDS = 6.0f;
    private static final int EDGE_SPOTS_MOST = 4;
    private float ladderHeldSeconds;
    private float edgeWalkSeconds;
    private final java.util.Set<IsoGridSquare> edgeTried = new java.util.HashSet<>();

    /** The zombie nearest the foot of the ladder she is going down: below its top, within LADDER_FOOT_TILES of it. */
    private IsoZombie atLadderFoot() {
        if (ladderFrom == null) {
            return null;
        }
        IsoZombie nearest = null;
        float best = LADDER_FOOT_TILES * LADDER_FOOT_TILES;
        java.util.ArrayList<IsoZombie> all = getCell().getZombieList();
        for (int i = 0; i < all.size(); i++) {
            IsoZombie zombie = all.get(i);
            if (zombie.isDead() || OtherNpcs.is(zombie) || ladderFrom.getZ() - zombie.getZ() < SAME_FLOOR_GAP) {
                continue;
            }
            float dx = zombie.getX() - (ladderFrom.getX() + 0.5f);
            float dy = zombie.getY() - (ladderFrom.getY() + 0.5f);
            if (dx * dx + dy * dy <= best) {
                nearest = zombie;
                best = dx * dx + dy * dy;
            }
        }
        return nearest;
    }

    /** A loaded gun in her hands and one below in her sight: she shoots it. The step's own result stays. */
    private boolean shootFromLadderTop() {
        HandWeapon loaded = loadedGun();
        IsoZombie seen = loaded == null || holdFire ? null : nearestBelow(GUN_HOLD_TILES);
        if (seen == null) {
            return false;
        }
        String keep = lastResult;
        shootBelow(seen, loaded);
        lastResult = keep;
        return true;
    }

    /** The climb itself is the walk ("go down" with no stairs): at its end she has arrived. */
    private boolean ladderEndsWalk;

    private void endLadder(String why) {
        boolean forWalk = ladderForWalk;
        if (ladderEndsWalk || (forWalk && HELD_AT_TOP.equals(why))) {
            ladderEndsWalk = false;
            if (why == null) {
                System.out.println("[LLMNPC] ladder: climbed to floor " + (int) getZ());
            } else {
                System.out.println("[LLMNPC] ladder: left it (" + why + ")");
            }
            ladder = null;
            ladderForWalk = false;
            laddersTried.clear();
            failures = 0;
            walkOrder = false;
            stopPath(why == null ? "arrived" : HELD_AT_TOP.equals(why) ? "zombies_below" : "no_stairs");
            if (why == null) {
                setPost();
            }
            return;
        }
        if (why != null) {
            laddersTried.add(ladder);
            System.out.println("[LLMNPC] ladder: left it (" + why + ")");
        } else {
            System.out.println("[LLMNPC] ladder: climbed to floor " + (int) getZ());
            laddersTried.clear();
        }
        ladder = null;
        ladderForWalk = false;
        failures = 0;
        if (!forWalk) {
            if (walking) stopPath("following");
        } else if (why == null) {
            wayRetry = 0;
            requestWalk();                  // up there: on to where she was sent
        } else {
            windowsDone();                  // back to asking for a way now and then
        }
    }

    /** Something else took over (a fight, treating, a new order): the climb is dropped, not counted
     * as failed; following or the walk asks for it again. */
    private void dropLadder() {
        if (ladder == null) return;
        System.out.println("[LLMNPC] ladder: dropped for something else");
        ladderHeld = false;
        ladder = null;
        ladderForWalk = false;
        ladderEndsWalk = false;
    }

    /** Aggressive and told to stay: every so often a walk round her post, then back to it. */
    private void steerPatrol() {
        if (fightStance != 2 || !postSet || walkOrder || walking || isSitOnGround() || care.busy()) {
            return;
        }
        if (patrolBlockedFor > 0) {
            patrolBlockedFor -= frameSeconds();
            return;
        }
        boolean away = Math.hypot(getX() - postX, getY() - postY) >= 2.0;
        // Back to her post as soon as nothing is close; a walk round it only when all is quiet.
        if (away ? nearestZombie(AWARE_TILES) != null : calmSeconds < 5 || (patrolIn -= frameSeconds()) > 0) {
            return;
        }
        patrolIn = PATROL_EVERY_SECONDS;
        IsoGridSquare post = getCell().getGridSquare((int) postX, (int) postY, (int) postZ);
        float gx = postX, gy = postY;
        if (!away) {
            IsoGridSquare spot = null;
            for (int tries = 0; tries < 10 && spot == null; tries++) {
                double angle = Math.random() * Math.PI * 2, gap = 3 + Math.random() * (PATROL_RADIUS_TILES - 3);
                IsoGridSquare sq = getCell().getGridSquare((int) (postX + Math.cos(angle) * gap), (int) (postY + Math.sin(angle) * gap), (int) postZ);
                if (sq != null && sq.isFree(false) && (post == null || sq.getBuilding() == post.getBuilding())) spot = sq;
            }
            if (spot == null) return;
            gx = spot.getX() + 0.5f;
            gy = spot.getY() + 0.5f;
        }
        // Her result stays what it was: a fight's "clear" overwritten by the walk back was never
        // read by the brain, which then took the fight as still running (2026-11-08).
        String result = lastResult;
        patrolWalking = true;
        startPath();
        lastResult = result;
        getPathFindBehavior2().pathToLocationF(gx, gy, postZ);
    }

    private float frameSeconds() {
        return GameTime.getInstance().getRealworldSecondsSinceLastUpdate();
    }

    private void requestFollowPath() {
        repathIn = FOLLOW_REPATH_SECONDS;
        // He stands where no one can walk (sitting on a couch or a chair, by a shelf): a path to his own square
        // fails every time, and following "could not reach" him 4 tiles off in the same room (2026-11-27). Then
        // the free square beside him, nearest to her.
        IsoGridSquare at = followTarget.getCurrentSquare();
        if (at != null && !at.isFree(false)) {
            IsoGridSquare spot = freeBeside(at);
            if (spot != null) {
                followSpotFor = at;
                getPathFindBehavior2().pathToLocationF(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ());
                return;
            }
        }
        followSpotFor = null;
        getPathFindBehavior2().pathToCharacter(followTarget);
    }

    /** His square when she was sent beside him instead (he stood where no one can walk); null otherwise. */
    private IsoGridSquare followSpotFor;

    /** The free square within 2 of this one, in its room if it has one, nearest to her. */
    private IsoGridSquare freeBeside(IsoGridSquare at) {
        IsoGridSquare best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -2; dx <= 2; dx++) {
            for (int dy = -2; dy <= 2; dy++) {
                if (dx == 0 && dy == 0) continue;
                IsoGridSquare sq = getCell().getGridSquare(at.getX() + dx, at.getY() + dy, at.getZ());
                if (sq == null || !sq.isFree(false) || at.isBlockedTo(sq) && Math.abs(dx) + Math.abs(dy) == 1) continue;
                double score = Math.hypot(dx, dy) * 2 + Math.hypot(sq.getX() - getX(), sq.getY() - getY()) * 0.1
                    + (sq.getRoom() == at.getRoom() ? 0 : 5);
                if (score < bestScore) {
                    bestScore = score;
                    best = sq;
                }
            }
        }
        return best;
    }

    /** The path ends where the target stood when it was asked for, so keep it current. */
    private void refreshFollowPath() {
        repathIn = FOLLOW_REPATH_SECONDS;
        if (detour) return;
        if (followSpotFor != null && followSpotFor == followTarget.getCurrentSquare()) return;   // he has not moved
        PathFindBehavior2 path = getPathFindBehavior2();
        float dx = followTarget.getX() - path.getTargetX();
        float dy = followTarget.getY() - path.getTargetY();
        if (!isClimbing() && Math.hypot(dx, dy) >= FOLLOW_REPATH_TILES) {
            requestFollowPath();
        }
    }

    /**
     * Steps her onto the nearest free square when she stands inside furniture, where no path can
     * start: put beside the player by a teleport or a restore, she landed in the clinic's chairs and
     * every walk failed in the first frame, for two days of tests (2026-11-08). True when she moved.
     */
    public boolean unstick() {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null || mine.isFree(false)) {
            return false;
        }
        if (stepOffTo != null) {
            // Just woken on a bed: a new order's walk fails on the bed square before the get-up ends. Use the
            // spot beside the bed in its own room (NpcCare.offBedSpot), not any square of the building
            // (2026-11-16), and clear it so she is not moved a second time mid-walk.
            IsoGridSquare spot = stepOffTo;
            stepOffTo = null;
            setX(spot.getX() + 0.5f);
            setY(spot.getY() + 0.5f);
            setZ(spot.getZ());                  // off the mattress (held above the floor while on it)
            setLastX(getX());
            setLastY(getY());
            setLastZ(getZ());
            setCurrent(spot);
            System.out.println("[LLMNPC] stood on the bed at " + mine.getX() + "," + mine.getY()
                + "; stepped off to " + spot.getX() + "," + spot.getY());
            return true;
        }
        for (int ring = 1; ring <= 3; ring++) {
            IsoGridSquare best = null;
            double bestGap = Double.MAX_VALUE;
            for (int dx = -ring; dx <= ring; dx++) {
                for (int dy = -ring; dy <= ring; dy++) {
                    if (Math.max(Math.abs(dx), Math.abs(dy)) != ring) continue;
                    IsoGridSquare spot = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                    if (spot == null || !spot.isFree(false) || spot.getBuilding() != mine.getBuilding()) continue;
                    double gap = Math.hypot(dx, dy);
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = spot;
                    }
                }
            }
            if (best != null) {
                float x = best.getX() + 0.5f, y = best.getY() + 0.5f, z = best.getZ();
                setX(x);
                setY(y);
                setZ(z);
                setLastX(x);
                setLastY(y);
                setLastZ(z);
                setCurrent(best);
                System.out.println("[LLMNPC] stood in furniture at " + mine.getX() + "," + mine.getY()
                    + "; stepped to " + best.getX() + "," + best.getY());
                return true;
            }
        }
        return false;
    }

    private float stillX = Float.NaN, stillY = Float.NaN, stillSeconds;
    private int stillNudges;
    private boolean detour;                 // out by a door first; then the path she was on (detourX/Y/Z)
    private float detourX, detourY, detourZ;

    /** The square outside the door of her building, on her floor, best for her and for the goal; null if none. */
    private IsoGridSquare doorOut(IsoGridSquare mine, float gx, float gy) {
        IsoGridSquare best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -14; dx <= 14; dx++) {
            for (int dy = -14; dy <= 14; dy++) {
                IsoGridSquare sq = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (sq == null) continue;
                var objects = sq.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    IsoObject o = objects.get(i);
                    boolean north;
                    if (o instanceof zombie.iso.objects.IsoDoor door) {
                        if (door.isLocked() && !door.IsOpen()) continue;
                        north = door.getNorth();
                    } else if (o instanceof zombie.iso.objects.IsoThumpable t && t.isDoor()) {
                        if (t.isLocked() && !t.IsOpen()) continue;
                        north = t.getNorth();
                    } else {
                        continue;
                    }
                    IsoGridSquare other = getCell().getGridSquare(sq.getX() - (north ? 0 : 1), sq.getY() - (north ? 1 : 0), sq.getZ());
                    if (other == null) continue;
                    IsoGridSquare in = sq.getBuilding() == mine.getBuilding() ? sq : other.getBuilding() == mine.getBuilding() ? other : null;
                    IsoGridSquare out = in == sq ? other : sq;
                    if (in == null || out.getBuilding() == mine.getBuilding() || !out.isFree(false)) continue;
                    double score = Math.hypot(out.getX() - mine.getX(), out.getY() - mine.getY())
                        + Math.hypot(out.getX() + 0.5 - gx, out.getY() + 0.5 - gy);
                    if (score < bestScore) {
                        bestScore = score;
                        best = out;
                    }
                }
            }
        }
        return best;
    }
    // Never frozen in place (2026-12-12): the game's walk speed is 0.8 less 0.15 for each level of exhaustion and
    // of heavy load, less her injuries, and it goes below zero when those come together (exhausted, overloaded and hurt
    // after a knock-out: -0.64). Her legs then walk on the spot, and walking keeps her endurance from coming back, so
    // she never got out of it; the stuck rescue below jumped her a tile every few seconds instead (she "flashed"). She
    // trudges at this speed at least. Leading animals keeps the game's own (it stops her on purpose).
    static final float WALK_SPEED_LEAST = 0.2f;

    @Override
    protected void calculateWalkSpeed() {
        super.calculateWalkSpeed();
        if (hasAttachedAnimals()) return;
        if (getVariableFloat("WalkSpeed", 1f) < WALK_SPEED_LEAST) setVariable("WalkSpeed", WALK_SPEED_LEAST);
        if (getVariableFloat("RunSpeed", 1f) < WALK_SPEED_LEAST) setVariable("RunSpeed", WALK_SPEED_LEAST);
    }

    private static final float STILL_MOST_SECONDS = 5f, STILL_NEAR_TILES = 2f;

    /**
     * Walking a path that never takes her anywhere: wedged between a table and its chairs, she held a good path for
     * minutes and did not move (2026-11-26; the frozen walk of 2026-11-21 too). After a few seconds she steps to the
     * free square beside her nearest the way she is going and asks for the path again. True when she was moved.
     */
    private boolean stillTooLong(PathFindBehavior2 path) {
        if (Float.isNaN(stillX) || Math.hypot(getX() - stillX, getY() - stillY) > 0.2) {
            if (!Float.isNaN(stillX) && Math.hypot(getX() - stillX, getY() - stillY) > 3) stillNudges = 0;
            stillX = getX();
            stillY = getY();
            stillSeconds = 0;
            return false;
        }
        float gx = path.getTargetX(), gy = path.getTargetY();
        // Already by where she is going (beside him, at the stove): standing there is not being stuck. Without this
        // she was moved about beside him, once onto his own square.
        if (Math.hypot(gx - getX(), gy - getY()) < STILL_NEAR_TILES
                || (followTarget != null && DistTo(followTarget) < STILL_NEAR_TILES + 1)) {
            stillSeconds = 0;
            return false;
        }
        if ((stillSeconds += frameSeconds()) < STILL_MOST_SECONDS) return false;
        stillSeconds = 0;
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) return false;
        // Her walk plays but carries her nowhere (2026-12-14: her animation files reloaded mid-run; the run played
        // with no movement in it for 5 s, then went blank): her animation set up again first, at most every 20 s.
        zombie.iso.Vector2 carried = new zombie.iso.Vector2();
        getDeferredMovement(carried);
        long nowMs = System.currentTimeMillis();
        if (carried.getLength() < 0.0001f && nowMs - stillRebuiltAt > 20000) {
            stillRebuiltAt = nowMs;
            System.out.println("[LLMNPC] walking on the spot at " + mine.getX() + "," + mine.getY() + ": her walk carries"
                + " her nowhere (" + getCurrentStateName() + "); pose reset: " + resetPose());
            path.pathToLocationF(gx, gy, path.getTargetZ());
            return true;
        }
        // The path planner goes through a smashed window, but the walk will not climb one with glass left in it
        // (PathFindBehavior2.checkDoorHoppableWindow): she clears the glass, as the game's Remove Broken Glass does,
        // and the climb goes on (2026-11-26: on the spot by the kitchen's smashed window for minutes).
        IsoWindow glass = glassyWindowNear(mine);
        if (glass != null) {
            faceThisObject(glass);
            glass.getSquare().playSound("RemoveBrokenGlass");
            glass.removeBrokenGlass();
            System.out.println("[LLMNPC] cleared the broken glass from the window at " + glass.getSquare().getX() + ","
                + glass.getSquare().getY() + " to climb through");
            path.pathToLocationF(gx, gy, path.getTargetZ());
            return true;
        }
        // The planner's path goes through an open window and the walk did not take it (2026-12-17: out on a porch
        // roof by an open window, after him indoors, she walked on the spot against it for minutes): the window
        // on her square's side nearest her goal, if she can climb it, she climbs herself.
        IsoWindow through = windowToward(mine, gx, gy);
        if (through != null) {
            System.out.println("[LLMNPC] walking on the spot at the window at " + through.getSquare().getX() + ","
                + through.getSquare().getY() + ": climbing through it");
            faceThisObject(through);
            climbThroughWindow(through);
            return true;
        }
        IsoGridSquare best = null;
        double bestScore = Double.MAX_VALUE;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                if (dx == 0 && dy == 0) continue;
                IsoGridSquare spot = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (spot == null || !spot.isFree(false) || mine.isBlockedTo(spot)) continue;
                if (followTarget != null && followTarget.getCurrentSquare() == spot) continue;   // never onto him
                double score = Math.hypot(spot.getX() + 0.5 - gx, spot.getY() + 0.5 - gy);
                if (score < bestScore) {
                    bestScore = score;
                    best = spot;
                }
            }
        }
        // Nudged twice and still stuck indoors: the path itself cannot be walked (out through a window over the
        // kitchen counter, 2026-11-26). Out by the nearest door of her building first, then on to where she was going.
        if (++stillNudges >= 3 && !detour && mine.getBuilding() != null) {
            IsoGridSquare out = doorOut(mine, gx, gy);
            if (out != null) {
                stillNudges = 0;
                detour = true;
                detourX = gx;
                detourY = gy;
                detourZ = path.getTargetZ();
                System.out.println("[LLMNPC] no way along the path from " + mine.getX() + "," + mine.getY()
                    + "; out by the door to " + out.getX() + "," + out.getY() + " first");
                path.pathToLocationF(out.getX() + 0.5f, out.getY() + 0.5f, out.getZ());
                return true;
            }
        }
        // Out by the door was tried and she is still walking on the spot (2026-12-10): the game's own path will
        // not take her there. She gives this way up: a job skips that target, a walk reports no way through (her
        // brain says she is stuck and goes another way, and the walk is tried again later).
        if (detour && stillNudges >= 4) {
            detour = false;
            stillNudges = 0;
            System.out.println("[LLMNPC] still stuck at " + mine.getX() + "," + mine.getY()
                + " after going round by the door: giving this way up");
            onPathFailed();
            return true;
        }
        if (best == null) return false;
        System.out.println("[LLMNPC] walking on the spot at " + mine.getX() + "," + mine.getY() + " for "
            + (int) STILL_MOST_SECONDS + " s; stepped to " + best.getX() + "," + best.getY() + " (" + animDebug() + ")");
        float x = best.getX() + 0.5f, y = best.getY() + 0.5f;
        setX(x);
        setY(y);
        setLastX(x);
        setLastY(y);
        setCurrent(best);
        stillX = x;
        stillY = y;
        path.pathToLocationF(gx, gy, path.getTargetZ());
        return true;
    }

    /**
     * A window between her square and the one beside it toward that spot, which she can climb now and which has a
     * floor on its far side (a porch roof, a room): never one over a drop (2026-12-17). Or null.
     */
    private IsoWindow windowToward(IsoGridSquare mine, float gx, float gy) {
        float dx = gx - (mine.getX() + 0.5f), dy = gy - (mine.getY() + 0.5f);
        int[][] sides = Math.abs(dx) >= Math.abs(dy)
            ? new int[][] {{(int) Math.signum(dx), 0}, {0, (int) Math.signum(dy)}}
            : new int[][] {{0, (int) Math.signum(dy)}, {(int) Math.signum(dx), 0}};
        for (int[] d : sides) {
            if (d[0] == 0 && d[1] == 0) continue;
            IsoGridSquare beside = getCell().getGridSquare(mine.getX() + d[0], mine.getY() + d[1], mine.getZ());
            IsoWindow window = beside == null ? null : mine.getWindowTo(beside);
            if (window != null && !window.isBarricaded() && (window.IsOpen() || (window.isSmashed() && window.isGlassRemoved()))
                    && beside.TreatAsSolidFloor() && window.canClimbThrough(this)) {
                return window;
            }
        }
        return null;
    }

    /** A smashed window with its glass still in, on an edge of a square within a tile of hers. */
    private IsoWindow glassyWindowNear(IsoGridSquare mine) {
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        for (int dx = -1; dx <= 1; dx++) {
            for (int dy = -1; dy <= 1; dy++) {
                IsoGridSquare a = getCell().getGridSquare(mine.getX() + dx, mine.getY() + dy, mine.getZ());
                if (a == null) continue;
                for (int[] d : sides) {
                    IsoGridSquare b = getCell().getGridSquare(a.getX() + d[0], a.getY() + d[1], a.getZ());
                    IsoWindow w = b == null ? null : a.getWindowTo(b);
                    if (w != null && w.isSmashed() && !w.isGlassRemoved() && !w.isBarricaded()) return w;
                }
            }
        }
        return null;
    }

    /** The engine reports a failed path or walking on the spot; try again, then give up. */
    private void onPathFailed() {
        if (ladder != null && ladderPhase == 0) {
            stopPath(ladderForWalk ? "walking" : "following");
            // Already at it (back from a step along the edge): a walk of no length is no failure.
            IsoGridSquare mine = getCurrentSquare();
            if (mine != null && (ladderDown ? getClimbLadderDown(mine) : getClimbLadder(mine)) == ladder) {
                ladderPhase = 1;
                return;
            }
            endLadder("no way to it");
            return;
        }
        if (ladder != null && ladderPhase == 3) {
            // No way to the spot along the edge: back to the ladder's top, which looks for another.
            stopPath(ladderForWalk ? "walking" : "following");
            ladderPhase = 0;
            ladderWalks = 1;
            walkToLadder();
            return;
        }
        if (forcing) {
            stopPath("forcing");        // the other side next (steerForce counts the walks)
            return;
        }
        if (windowing && windowPhase == 0) {
            if (windowShortcut) endShortcut("no way to it");
            else if (!nextWindow("no way to it")) windowsDone();   // that window's outside is shut to her too
            return;
        }
        if (strolling) {
            strolling = false;       // a stroll that finds no way is just not taken
            stopPath("blocked");
            return;
        }
        routeFailures++;
        unstick();
        if (backing) {
            backFailures++;            // try another way back next frame; no waiting mid-fight
            stopPath(fightResult());
            return;
        }
        failures++;
        if (fleeing) {
            stopPath(lastResult);
            fleeTurn = (failures % 2 == 1 ? 1 : -1) * ((failures + 1) / 2) * FLEE_TURN_RADIANS;
            if (failures >= MAX_FLEE_PATH_FAILURES) {
                endFlee("flee_failed");
            }
            return;
        }
        if (retreating()) {
            retreatBlocked = retreatHeading;   // try another way next time
            if (failures >= MAX_RETREAT_PATH_FAILURES) {
                cornered = true;               // nowhere to back off to: stand and fight
            }
            stopPath("retreating");
            retryIn = 0;
            return;
        }
        if (inFight() && lastTarget != null && lastTarget.isProne()) {
            // A downed one she cannot get beside (on furniture, behind a table): a ground
            // swing reaches it from any open spot within reach, so try those first.
            stompNeeded = false;
            failures = 0;
            retryIn = 0;
            if (headToReachSpot(lastTarget)) {
                return;
            }
            // None works: leave it rather than stand waiting (froze her indoors).
            ignore(lastTarget);
            stompNeeded = false;
            failures = 0;
            stopPath(fightResult());
            retryIn = 0;
            return;
        }
        if (inFight() && approachTarget != null && !approachTarget.isDead()) {
            // No way to its own square (wedged between furniture): go to a spot beside it,
            // within reach, as a player would. None left to try: leave it for a while.
            failures = 0;
            retryIn = 0;
            if (headToReachSpot(approachTarget)) {
                return;
            }
            System.out.println("[LLMNPC] no reach spot works; leaving the zombie at "
                + (int) approachTarget.getX() + "," + (int) approachTarget.getY() + " for now");
            ignore(approachTarget);
            approachTarget = null;
            spotFor = null;
            stopPath(fightResult());
            return;
        }
        if (inFight()) {
            if (failures < MAX_FIGHT_PATH_FAILURES) {
                stopPath(fightResult());
                retryIn = RETRY_SECONDS;
            } else {
                endFight("failed");
            }
            return;
        }
        if (patrolWalking) {
            patrolWalking = false;   // that spot is shut to her: another next time
            patrolBlockedFor = 10;
            stopPath(lastResult);
            retryIn = 0;
            return;
        }
        if (care.walking()) {
            care.pathFailed();
            stopPath(lastResult);
            retryIn = 0;
            return;
        }
        if (jobs.walking()) {
            stopPath(lastResult);
            jobs.pathFailed();
            retryIn = 0;
            return;
        }
        if (looting) {
            // No way to that spot beside the container: the next spot at once, no retries of
            // this one. Retrying each spot, a locked grocery cost her about 25 s a shelf (2026-11-08).
            failures = 0;
            retryIn = 0;
            stopPath("looting");
            return;
        }
        boolean retry = followTarget != null || failures <= MAX_WALK_RETRIES;
        if (!retry && walkOrder && wayWaited < WAY_WAIT_MOST_SECONDS) {
            if (Math.abs(goalZ - getZ()) >= 0.9f && startLadderTo(goalX, goalY, goalZ, true)) {
                return;
            }
            if (startWindowEntry()) {
                return;
            }
            wayRetry = wayRetry <= 0 ? WAY_RETRY_FIRST_SECONDS : Math.min(wayRetry * 2, WAY_RETRY_MOST_SECONDS);
            wayWaited += wayRetry;
            stopPath("blocked");
            retryIn = wayRetry;
            return;
        }
        walkOrder = walkOrder && retry;
        stopPath(retry ? "retrying" : "failed");
        retryIn = retry ? RETRY_SECONDS : 0;
        if (retry) {
            stalls++;
        }
    }

    /** Her walk's goal is inside a building and she stopped outside it, more than a step from the goal. */
    private boolean endedOutsideGoalBuilding() {
        IsoGridSquare goal = getCell().getGridSquare((int) Math.floor(goalX), (int) Math.floor(goalY), (int) Math.floor(goalZ));
        IsoGridSquare mine = getCurrentSquare();
        if (goal == null || mine == null || goal.getBuildingDef() == null) return false;
        if (goal.getZ() != mine.getZ()) return true;          // the stairs never taken
        return mine.getBuildingDef() != goal.getBuildingDef() && Math.hypot(goalX - getX(), goalY - getY()) > 1.5;
    }

    /** Starts on a window of the building her walk leads into; false when there is none to try. */
    private boolean startWindowEntry() {
        IsoGridSquare goal = getCell().getGridSquare((int) Math.floor(goalX), (int) Math.floor(goalY), (int) Math.floor(goalZ));
        IsoGridSquare mine = getCurrentSquare();
        BuildingDef def = buildingBehind(goal);
        if (goal == null || mine == null || def == null || goal.getZ() != mine.getZ() || mine.getBuildingDef() == def) {
            return false;
        }
        windowBuilding = def;
        windowFollow = false;
        return nextWindow(null);
    }

    /** Following him and no path: he is in a building she cannot get into by a door, so its windows. */
    private boolean startWindowFollow() {
        IsoGridSquare mine = getCurrentSquare();
        IsoGridSquare his = followTarget.getCurrentSquare();
        BuildingDef def = his == null ? null : his.getBuildingDef();
        if (mine == null || def == null || def == mine.getBuildingDef() || def == windowFollowGaveUp) return false;
        windowBuilding = def;
        windowFollow = true;
        if (nextWindow(null)) return true;
        windowFollow = false;
        windowFollowGaveUp = def;
        return false;
    }

    /** The building a walk's goal belongs to: its own, or for a door or window on its edge (sent to a locked
     * front door, 2026-11-14), the building on the other side of it. */
    private BuildingDef buildingBehind(IsoGridSquare goal) {
        if (goal == null) return null;
        if (goal.getBuildingDef() != null) return goal.getBuildingDef();
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        for (int[] d : sides) {
            IsoGridSquare n = getCell().getGridSquare(goal.getX() + d[0], goal.getY() + d[1], goal.getZ());
            if (n != null && n.getBuildingDef() != null && (hasPortal(goal) || hasPortal(n))) return n.getBuildingDef();
        }
        return null;
    }

    static boolean hasPortalOn(IsoGridSquare square) {
        return square != null && hasPortal(square);
    }

    private static boolean hasPortal(IsoGridSquare square) {
        var objects = square.getObjects();
        for (int i = 0; i < objects.size(); i++) {
            Object o = objects.get(i);
            if (o instanceof zombie.iso.objects.IsoDoor || o instanceof zombie.iso.objects.IsoWindow
                    || (o instanceof zombie.iso.objects.IsoThumpable t && t.isDoor())) return true;
        }
        return false;
    }

    /** The nearest window of that building she has not tried that she could get through; false when none. */
    private boolean nextWindow(String why) {
        if (windowAt != null && why != null) {
            windowsTried.add(windowAt);
            System.out.println("[LLMNPC] window entry: left one (" + why + ")");
        }
        windowing = false;
        windowAt = null;
        windowShortcut = false;
        windowSmash = false;
        BuildingDef def = windowBuilding;
        IsoGridSquare mine = getCurrentSquare();
        if (def == null || mine == null) return false;
        zombie.iso.objects.IsoWindow best = null;
        IsoGridSquare bestOutside = null;
        double bestGap = Double.MAX_VALUE;
        for (int x = def.getX() - 1; x <= def.getX2() + 1; x++) {
            for (int y = def.getY() - 1; y <= def.getY2() + 1; y++) {
                IsoGridSquare square = getCell().getGridSquare(x, y, mine.getZ());
                if (square == null) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    if (!(objects.get(i) instanceof zombie.iso.objects.IsoWindow window) || windowsTried.contains(window)) continue;
                    if (window.isBarricaded() || (window.isPermaLocked() && !window.IsOpen() && !window.isSmashed())) continue;
                    if (!window.IsOpen() && !window.isSmashed() && window.isLocked()) continue;
                    IsoGridSquare other = window.isNorth()
                        ? getCell().getGridSquare(x, y - 1, mine.getZ()) : getCell().getGridSquare(x - 1, y, mine.getZ());
                    IsoGridSquare inside = window.getIndoorSquare();
                    IsoGridSquare outside = inside == square ? other : square;
                    if (outside == null || outside.getBuildingDef() == def || !outside.isFree(false)) continue;
                    double gap = Math.hypot(outside.getX() + 0.5 - getX(), outside.getY() + 0.5 - getY());
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = window;
                        bestOutside = outside;
                    }
                }
            }
        }
        if (best == null || windowsTried.size() >= 6) return false;
        windowAt = best;
        windowOutside = bestOutside;
        windowing = true;
        windowPhase = 0;
        windowSeconds = 0;
        retryIn = 0;
        System.out.println("[LLMNPC] window entry: trying the window at " + best.getSquare().getX() + "," + best.getSquare().getY());
        walking = true;
        lastResult = "window";          // the brain hears she is trying a window, not that she is stuck
        getPathFindBehavior2().pathToLocationF(bestOutside.getX() + 0.5f, bestOutside.getY() + 0.5f, bestOutside.getZ());
        return true;
    }

    /** No window let her in: back to asking for a way now and then (the slowing retries). */
    private void windowsDone() {
        if (!windowSmash && smashRound()) return;
        windowing = false;
        windowSmash = false;
        if (windowFollow) {
            windowFollow = false;
            windowFollowGaveUp = windowBuilding;
            System.out.println("[LLMNPC] window entry: no window lets her in after him");
            stopPath("following");
            retryIn = RETRY_SECONDS;
            return;
        }
        stopPath("blocked");
        wayRetry = wayRetry <= 0 ? WAY_RETRY_FIRST_SECONDS : Math.min(wayRetry * 2, WAY_RETRY_MOST_SECONDS);
        wayWaited += wayRetry;
        retryIn = wayRetry;
    }

    /** Last resort: the nearest closed window of that building, broken (never home's while she follows him). */
    private boolean smashRound() {
        BuildingDef def = windowBuilding;
        IsoGridSquare mine = getCurrentSquare();
        if (def == null || mine == null) return false;
        IsoWindow best = null;
        IsoGridSquare bestOutside = null;
        double bestGap = Double.MAX_VALUE;
        for (int x = def.getX() - 1; x <= def.getX2() + 1; x++) {
            for (int y = def.getY() - 1; y <= def.getY2() + 1; y++) {
                IsoGridSquare square = getCell().getGridSquare(x, y, mine.getZ());
                if (square == null) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    if (!(objects.get(i) instanceof IsoWindow window) || window.IsOpen() || window.isSmashed()) continue;
                    if (window.isBarricaded() || window.isPermaLocked()) continue;
                    if (windowFollow && homeAt(square)) continue;
                    IsoGridSquare other = window.isNorth()
                        ? getCell().getGridSquare(x, y - 1, mine.getZ()) : getCell().getGridSquare(x - 1, y, mine.getZ());
                    IsoGridSquare inside = window.getIndoorSquare();
                    IsoGridSquare outside = inside == square ? other : square;
                    if (outside == null || outside.getBuildingDef() == def || !outside.isFree(false)) continue;
                    double gap = Math.hypot(outside.getX() + 0.5 - getX(), outside.getY() + 0.5 - getY());
                    if (gap < bestGap) {
                        bestGap = gap;
                        best = window;
                        bestOutside = outside;
                    }
                }
            }
        }
        if (best == null) return false;
        windowAt = best;
        windowOutside = bestOutside;
        windowing = true;
        windowShortcut = false;
        windowSmash = true;
        windowPhase = 0;
        windowSeconds = 0;
        retryIn = 0;
        System.out.println("[LLMNPC] window entry: every way in tried: to break the window at " + best.getSquare().getX()
            + "," + best.getSquare().getY());
        walking = true;
        lastResult = "window";
        getPathFindBehavior2().pathToLocationF(bestOutside.getX() + 0.5f, bestOutside.getY() + 0.5f, bestOutside.getZ());
        return true;
    }

    /** Whether a square is in his marked home area (the mod's Lua keeps it). */
    private static boolean homeAt(IsoGridSquare square) {
        try {
            Object fn = zombie.Lua.LuaManager.getFunctionObject("LLMNPC_HomeAt");
            if (fn == null) return false;
            var ret = zombie.Lua.LuaManager.caller.protectedCall(zombie.Lua.LuaManager.thread, fn,
                (double) square.getX(), (double) square.getY(), (double) square.getZ());
            return ret.isSuccess() && !ret.isEmpty() && Boolean.TRUE.equals(ret.getFirst());
        } catch (RuntimeException exc) {
            return false;
        }
    }

    /** On a walk or after him, a window that saves her clearly more than the way round: she takes it. */
    private void tryWindowShortcut(PathFindBehavior2 path) {
        long now = System.currentTimeMillis();
        if (now - shortcutCheckedAt < 1500) return;
        shortcutCheckedAt = now;
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null || getPath2() == null || Math.abs(path.getTargetZ() - getZ()) > 0.5f) return;
        float planned = path.getPathLength();
        if (planned < SHORTCUT_SAVES_TILES + 4) return;
        float gx = path.getTargetX(), gy = path.getTargetY();
        IsoWindow best = null;
        IsoGridSquare bestNear = null, bestFar = null;
        double bestCost = Double.MAX_VALUE;
        int z = mine.getZ();
        for (int x = mine.getX() - SHORTCUT_SEARCH_TILES; x <= mine.getX() + SHORTCUT_SEARCH_TILES; x++) {
            for (int y = mine.getY() - SHORTCUT_SEARCH_TILES; y <= mine.getY() + SHORTCUT_SEARCH_TILES; y++) {
                IsoGridSquare square = getCell().getGridSquare(x, y, z);
                if (square == null) continue;
                var objects = square.getObjects();
                for (int i = 0; i < objects.size(); i++) {
                    if (!(objects.get(i) instanceof IsoWindow window) || windowsTried.contains(window)) continue;
                    if (window.isBarricaded() || (window.isPermaLocked() && !window.IsOpen() && !window.isSmashed())) continue;
                    IsoGridSquare other = window.isNorth()
                        ? getCell().getGridSquare(x, y - 1, z) : getCell().getGridSquare(x - 1, y, z);
                    if (other == null) continue;
                    double toSquare = Math.hypot(square.getX() + 0.5 - getX(), square.getY() + 0.5 - getY());
                    double toOther = Math.hypot(other.getX() + 0.5 - getX(), other.getY() + 0.5 - getY());
                    IsoGridSquare near = toSquare <= toOther ? square : other;
                    IsoGridSquare far = near == square ? other : square;
                    if (!near.isFree(false) || !far.isFree(false)) continue;
                    if (!window.IsOpen() && !window.isSmashed() && window.isLocked() && window.getIndoorSquare() != near) continue;
                    // A first guess in straight lines, then the steps a walk really takes on each side (round a
                    // table, through a doorway), so a wall between never makes a window look close.
                    double guess = Math.min(toSquare, toOther) + 1 + Math.hypot(far.getX() + 0.5 - gx, far.getY() + 0.5 - gy);
                    if (guess + SHORTCUT_SAVES_TILES >= planned || guess >= planned * SHORTCUT_MOST_SHARE || guess >= bestCost) continue;
                    int toNear = gridSteps(mine, near, SHORTCUT_SEARCH_TILES * 2);
                    if (toNear < 0) continue;
                    IsoGridSquare goal = getCell().getGridSquare((int) gx, (int) gy, z);
                    double straight = Math.hypot(far.getX() + 0.5 - gx, far.getY() + 0.5 - gy);
                    int fromFar = goal == null ? -1 : gridSteps(far, goal, 24);
                    if (fromFar < 0 && straight <= 20) continue;
                    double cost = toNear + 1 + (fromFar < 0 ? straight : fromFar);
                    if (cost + SHORTCUT_SAVES_TILES >= planned || cost >= planned * SHORTCUT_MOST_SHARE || cost >= bestCost) continue;
                    bestCost = cost;
                    best = window;
                    bestNear = near;
                    bestFar = far;
                }
            }
        }
        if (best == null) return;
        System.out.println("[LLMNPC] window on the way: the window at " + best.getSquare().getX() + "," + best.getSquare().getY()
            + " (about " + Math.round(bestCost) + " tiles instead of " + Math.round(planned) + ")");
        windowAt = best;
        windowOutside = bestNear;
        windowFar = bestFar;
        windowShortcut = true;
        windowSmash = false;
        windowing = true;
        windowPhase = 0;
        windowSeconds = 0;
        path.pathToLocationF(bestNear.getX() + 0.5f, bestNear.getY() + 0.5f, z);
    }

    /** Steps of a walk from one square to another on one floor (four ways, walls, closed doors and furniture in the
     *  way), at most max; -1 when it takes more or there is no way. */
    private int gridSteps(IsoGridSquare from, IsoGridSquare to, int max) {
        if (from == null || to == null || from.getZ() != to.getZ()) return -1;
        if (from == to) return 0;
        java.util.ArrayDeque<IsoGridSquare> queue = new java.util.ArrayDeque<>();
        java.util.HashMap<IsoGridSquare, Integer> steps = new java.util.HashMap<>();
        queue.add(from);
        steps.put(from, 0);
        int[][] sides = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
        while (!queue.isEmpty()) {
            IsoGridSquare a = queue.poll();
            int s = steps.get(a);
            if (s >= max) continue;
            for (int[] d : sides) {
                IsoGridSquare b = getCell().getGridSquare(a.getX() + d[0], a.getY() + d[1], a.getZ());
                if (b == null || steps.containsKey(b) || a.isBlockedTo(b) || a.isWindowTo(b) || a.isWindowBlockedTo(b)) continue;
                if (b != to && !b.isFree(false)) continue;
                if (b == to) return s + 1;
                steps.put(b, s + 1);
                queue.add(b);
            }
        }
        return -1;
    }

    /** Through the window on the way, or given it up: on to where she was going, or after him. */
    private void endShortcut(String why) {
        if (why != null) {
            windowsTried.add(windowAt);
            System.out.println("[LLMNPC] window on the way: left it (" + why + ")");
        } else {
            windowsTried.clear();
        }
        windowing = false;
        windowShortcut = false;
        windowAt = null;
        shortcutCheckedAt = System.currentTimeMillis();
        if (followTarget != null && !walkOrder) {
            stopPath("following");
        } else {
            requestWalk();
        }
    }

    /** Beside the window: open it, climb through, then walk on to where she was going. */
    private void steerWindowEntry() {
        zombie.iso.objects.IsoWindow window = windowAt;
        if (window == null || window.getSquare() == null) {
            windowing = false;
            return;
        }
        if (windowPhase == 0) {
            return;                     // walking there; the path's end moves her on
        }
        windowSeconds += frameSeconds();
        IsoGridSquare mine = getCurrentSquare();
        if (windowPhase == 2 && windowShortcut) {
            if (mine != null && !isClimbing() && !isClimbingThroughWindow(window)
                    && Math.hypot(windowFar.getX() + 0.5 - getX(), windowFar.getY() + 0.5 - getY()) < 1.2) {
                System.out.println("[LLMNPC] window on the way: through");
                endShortcut(null);
            } else if (windowSeconds > WINDOW_STEP_SECONDS) {
                endShortcut("could not climb through");
            }
            return;
        }
        if (windowPhase == 2) {
            if (mine != null && mine.getBuildingDef() == windowBuilding && !isClimbing() && !isClimbingThroughWindow(window)) {
                windowing = false;      // in: on to the place she was sent, or after him
                System.out.println("[LLMNPC] window entry: in");
                failures = 0;
                wayRetry = 0;
                // This window stays tried for this walk (2026-12-16: in by a window, her goal was still out of
                // reach from that room, so she walked out by the door and climbed in by the same window again and
                // again for over a minute). A next try takes another window, and six tried end the walk.
                windowsTried.add(window);
                if (windowFollow) {
                    windowFollow = false;
                    stopPath("following");
                } else {
                    requestWalk();
                }
            } else if (windowSeconds > WINDOW_STEP_SECONDS) {
                if (!nextWindow("could not climb through")) windowsDone();
            }
            return;
        }
        faceThisObject(window);
        if (windowSmash && !window.IsOpen() && !window.isSmashed()) {
            System.out.println("[LLMNPC] window entry: no other way in: she breaks the window at "
                + window.getSquare().getX() + "," + window.getSquare().getY());
            window.smashWindow();
            return;
        }
        if (window.isSmashed() && !window.isGlassRemoved()) {
            window.getSquare().playSound("RemoveBrokenGlass");
            window.removeBrokenGlass();
            System.out.println("[LLMNPC] cleared the broken glass from the window at " + window.getSquare().getX() + ","
                + window.getSquare().getY() + " to climb through");
            return;
        }
        if (!window.IsOpen() && !window.isSmashed()) {
            boolean fromInside = mine != null && window.getIndoorSquare() == mine;
            if (window.isLocked() && !fromInside) {
                if (windowShortcut) endShortcut("locked");
                else if (!nextWindow("locked")) windowsDone();
                return;
            }
            window.ToggleWindow(this);
            if (!window.IsOpen()) {
                if (windowSeconds > WINDOW_STEP_SECONDS) {
                    if (windowShortcut) endShortcut("would not open");
                    else if (!nextWindow("would not open")) windowsDone();
                }
                return;
            }
        }
        if (window.canClimbThrough(this)) {
            climbThroughWindow(window);
            windowPhase = 2;
            windowSeconds = 0;
        } else if (windowSeconds > WINDOW_STEP_SECONDS) {
            if (windowShortcut) endShortcut("no room to climb");
            else if (!nextWindow("no room to climb")) windowsDone();
        }
    }

    /** A walk with no way through yet, waiting for the next try (or strolling meanwhile). */
    private boolean waitingForWay() {
        return walkOrder && followTarget == null
            && (strolling || (!walking && retryIn > 0 && "blocked".equals(lastResult)));
    }

    private void idleWhileBlocked() {
        float dt = frameSeconds();
        idleSeconds += dt;
        if (Float.isNaN(idleAnchorX)) {
            idleAnchorX = getX();
            idleAnchorY = getY();
        }
        if (strolling || isSitOnGround()) {
            return;
        }
        if (nearestZombie(AWARE_TILES) != null) {
            return;                  // one about: no sitting or strolling; her reflexes watch it
        }
        if (idleSeconds >= IDLE_SIT_AFTER_SECONDS && retryIn >= IDLE_SIT_LEFT_SECONDS) {
            reportEvent("EventSitOnGround");
            return;
        }
        if ((idleStrollIn -= dt) <= 0 && retryIn > 6f) {
            idleStrollIn = IDLE_STROLL_SECONDS + idleRandom.nextFloat() * 10f;
            IsoGridSquare spot = strollSpot();
            if (spot != null) {
                strolling = true;
                walking = true;          // lastResult stays "blocked": the brain still sees the wait
                getPathFindBehavior2().pathToLocationF(spot.getX() + 0.5f, spot.getY() + 0.5f, spot.getZ());
                return;
            }
        }
        if ((idleLookIn -= dt) <= 0) {
            idleLookIn = IDLE_LOOK_MIN_SECONDS + idleRandom.nextFloat() * (IDLE_LOOK_MAX_SECONDS - IDLE_LOOK_MIN_SECONDS);
            IsoPlayer player = IsoPlayer.players[0];   // getInstance() is whoever is updating: her, in her own update
            if (player != null && player != this && sameFloor(player) && DistTo(player) < 20 && idleRandom.nextFloat() < 0.35f) {
                faceThisObject(player);
            } else {
                double a = idleRandom.nextDouble() * Math.PI * 2;
                faceLocation(getX() + (float) Math.cos(a) * 3, getY() + (float) Math.sin(a) * 3);
            }
        }
    }

    /** A free square a few tiles from where she got stuck, on her floor; null when none turns up. */
    private IsoGridSquare strollSpot() {
        IsoGridSquare mine = getCurrentSquare();
        if (mine == null) return null;
        for (int i = 0; i < 8; i++) {
            int dx = idleRandom.nextInt(IDLE_STROLL_TILES * 2 + 1) - IDLE_STROLL_TILES;
            int dy = idleRandom.nextInt(IDLE_STROLL_TILES * 2 + 1) - IDLE_STROLL_TILES;
            IsoGridSquare spot = getCell().getGridSquare((int) Math.floor(idleAnchorX) + dx, (int) Math.floor(idleAnchorY) + dy, mine.getZ());
            if (spot != null && spot != mine && spot.isFree(false) && Math.abs(dx) + Math.abs(dy) >= 2) return spot;
        }
        return null;
    }

    private void waitForRetry() {
        if (retryIn <= 0) {
            return;
        }
        if (care.busy()) {
            return;                  // a meal or a drink while she waits: the try comes after it
        }
        retryIn -= frameSeconds();
        if (retryIn <= 0 && followTarget == null && !inFight() && !fleeing && !treating) {
            if (strolling || isSitOnGround()) {
                strolling = false;
                setSitOnGround(false);
            }
            idleSeconds = 0;
            requestWalk();
        }
    }

    /**
     * A gun with no rounds left, in it or in her bag, is no weapon: she draws her best melee
     * weapon from her bag. Left shoving with an empty pistol, she died twice after tests.
     * The full choice between gun and melee belongs to the hybrid combat module.
     */
    private void drawMeleeIfGunDry() {
        HandWeapon gun = gunInHands();
        if (gun == null || reloading || racking || gun.isJammed() || loadedGun() != null || hasRounds(gun)) {
            return;
        }
        HandWeapon best = null;
        for (InventoryItem item : getInventory().getItems()) {
            if (item instanceof HandWeapon weapon && !weapon.isRanged() && !weapon.isBroken()
                    && (best == null || weapon.getMaxDamage() > best.getMaxDamage())) {
                best = weapon;
            }
        }
        if (best == null) {
            return;
        }
        setPrimaryHandItem(best);
        setSecondaryHandItem(best.isTwoHandWeapon() ? best : null);
        resetEquippedHandsModels();
        System.out.println("[LLMNPC] gun empty, no rounds left: drew " + best.getFullType());
    }

    private void drive() {
        if (down.active() || down.rising()) {
            vars.justMoved = false;
            vars.aiming = false;        // aiming she cannot sit down (the aim state has no way to the ground)
            strafing = false;
            if (walking) stopPath("unconscious");
            down.steer();
            return;
        }
        if (stepOffTo != null && !isOnBed()) {
            // Out of bed: the get-up does not move her (no root motion for her), so off the bed by hand.
            IsoGridSquare spot = stepOffTo;
            stepOffTo = null;
            setX(spot.getX() + 0.5f);
            setY(spot.getY() + 0.5f);
            setZ(spot.getZ());                  // off the mattress (held above the floor while on it)
            setLastX(getX());
            setLastY(getY());
            setLastZ(getZ());
            setCurrent(spot);
        }
        IsoObject bed = care.lyingBed();
        if (bed != null && bed.getSquare() != null && isOnBed() && getVariableBoolean("OnBedStarted")) {
            float onTop = bed.getSquare().getZ() + ON_MATTRESS;
            setZ(onTop);
            setLastZ(onTop);
            // Not a fall: held up with no floor under her, the engine counted one and the landing downed
            // her (2026-11-20).
            setbFalling(false);
            setFallTime(0.0f);
            setLastFallSpeed(0.0f);
            clearFallDamage();
        }
        if (ride.reseating()) {
            // Loaded while she sat in a vehicle: take the saved seat again once it has loaded.
            vars.justMoved = false;
            ride.steerReseat();
            return;
        }
        if (ride.seated()) {
            // In a vehicle the vehicle carries her: no steering, no reflexes (a passenger cannot fight).
            vars.justMoved = false;
            vars.aiming = false;
            if (getOutOrder || needsFeet()) {
                // Out first (once the vehicle stops), then the order goes on on foot.
                if (walking) {
                    getPathFindBehavior2().cancel();
                    setPath2(null);
                    setMoving(false);
                    walking = false;
                    walkAfterRide = walkOrder;
                }
                ride.leave();
            } else if (walking) {
                stopPath("riding");
            }
            ride.steer(followTarget);
            watchGetIn();
            return;
        }
        if (holdStillSeconds > 0 && care.lyingBed() != null) {
            holdStillSeconds -= frameSeconds();   // in bed she lies still anyway; her rest goes on (keepSleeping)
        } else if (holdStillSeconds > 0) {
            // Being treated (bandaged): standing still, or the game's bandaging stops ("patient moved").
            holdStillSeconds -= frameSeconds();
            if (poseAnim != null && (poseSeconds -= frameSeconds()) <= 0) endPose();
            vars.justMoved = false;
            vars.aiming = false;
            if (walking) stopPath("held");
            IsoPlayer player = IsoPlayer.players[0];
            if (player != null) faceThisObject(player);
            down.watchUp();
            return;
        }
        if (poseAnim != null) endPose();
        down.watchUp();
        strafing = false;
        vars.aiming = holdAim;     // a rod held out to fish (LLMNPC_Work): the game's fishing pose is an aim
        vars.strafeX = 0;
        vars.strafeY = 0;
        waitForRetry();
        unstickSwing();
        if (boxedSeconds > 0) {
            boxedSeconds -= frameSeconds();
        }
        updateSenses();
        sinceRun += frameSeconds();
        if (orderHoldSeconds > 0) {
            orderHoldSeconds -= frameSeconds();
        }
        countHoldBack();
        watchBlankAnimation();
        rollClimb();
        watchStrayPose();
        fidget();
        if (care.keepSleeping()) {
            vars.justMoved = false;   // asleep: no reflexes, no steering; she wakes first (NpcCare)
            return;
        }
        watchReflexes();
        if (care.busy() && !care.asleep() && (fleeing || inFight() || treating)) {
            care.cancel();            // a fight or a wound comes before a meal
        }
        if (jobs.busy() && (fleeing || inFight() || treating)) {
            jobs.interrupt();         // and before work
        }
        care.watchNeeds();
        care.watchPosture();
        care.watchLight();
        care.watchHands();
        if (treatAnimating && (fleeing || inFight())) {
            stopTreatAnimation();
        }
        drawMeleeIfGunDry();
        // An empty gun is reloaded when nothing is close, in a fight or out of one.
        HandWeapon gun = gunInHands();
        if (reloading && (gun == null || fleeing || treating)) {
            stopReload();
        }
        if (racking && (gun == null || fleeing || treating)) {
            stopRack();
        }
        // A jam is cleared by racking, not by a fresh magazine (vanilla: a magazine goes in
        // a jammed gun, but it still has to be racked to fire).
        // An empty chamber with shells in it is racked too: a pump shotgun after each shot, or one that came
        // loaded but not chambered. She pulled a dry trigger 24 times at a zombie 6 tiles off (2026-11-14).
        boolean emptyChamber = gun != null && gun.haveChamber() && !gun.isRoundChambered() && !gun.isJammed()
            && gun.getCurrentAmmoCount() >= gun.getAmmoPerShoot();
        if (!racking && !reloading && !breakingContact && gun != null && (gun.isJammed() || emptyChamber) && !fleeing && !treating
                && nearestStanding(RELOAD_START_TILES) == null) {
            startRack(gun);
        }
        // Reloading she can walk (as vanilla lets a player, though not run), so she starts as
        // soon as none is on her: waiting for 3.5 clear tiles made her run, reload, get caught,
        // run again.
        // An empty magazine with only the chambered round left is topped up in a lull, as a
        // player does, rather than carried into the next fight one shot from empty.
        boolean emptyGun = gun != null && !gun.isJammed() && loadedGun() == null;
        boolean lull = gun != null && gun.getCurrentAmmoCount() == 0 && nearestStanding(GUN_RANGE_TILES) == null;
        if (!reloading && !racking && !breakingContact && gun != null && !fleeing && !treating && (emptyGun || lull)
                && hasRounds(gun) && nearestStanding(RELOAD_START_TILES) == null) {
            startReload(gun);
        }
        if (strolling && (reloading || racking || fleeing || inFight() || treating || care.busy() || looting)) {
            strolling = false;       // something real took over: its own path, not a stroll
        }
        if (windowing && (fleeing || inFight() || treating || care.busy() || looting
                || (windowFollow ? followTarget == null : !walkOrder))) {
            windowing = false;       // a fight or a new order: the window can wait
            windowFollow = false;
        }
        if (ladder != null && ladderPhase < 2 && (fleeing || inFight() || treating || care.busy() || looting
                || (ladderForWalk ? !walkOrder : followTarget == null))) {
            dropLadder();
        }
        if (windowing && windowFollow && followTarget != null && followTarget.getCurrentSquare() != null
                && followTarget.getCurrentSquare().getBuildingDef() != windowBuilding) {
            windowing = false;       // he left that building: just follow
            windowFollow = false;
            stopPath("following");
        }
        boolean foeNow = !reloading && !racking && foeToFight();
        if (foeFight && !foeNow) {
            endFoe();
        }
        fightBranch = reloading ? "reload" : racking ? "rack" : fleeing ? "flee" : foeNow ? "foe" : inFight() ? "fight?"
            : treating ? "treat" : care.busy() ? "care" : "follow";
        NpcJobs.warmMeaning();
        if (reloading) {
            steerReload(gun);
        } else if (racking) {
            steerRack(gun);
        } else if (fleeing) {
            steerFlee();
        } else if (foeNow) {
            steerFoe();
        } else if (inFight()) {
            steerFight();
            traceFight();
        } else if (treating) {
            steerTreat();
        } else if (care.busy()) {
            if (jobs.busy()) jobs.pause();
            care.steer();
        } else if (jobs.busy()) {
            try {
                jobs.steer();
            } catch (RuntimeException exc) {
                System.out.println("[LLMNPC] job failed: " + exc);
                jobs.interrupt();
            }
        } else if (looting) {
            try {
                steerLoot();
            } catch (RuntimeException exc) {
                // A search that fails must end, not repeat its failure every frame with her frozen.
                System.out.println("[LLMNPC] loot failed: " + exc);
                endLoot("loot_error");
            }
        } else if (forcing) {
            steerForce();
        } else if (ride.active()) {
            ride.steer(followTarget);          // on the way to a seat (she walks; the path code below runs)
            watchGetIn();
        } else if (followTarget != null && followTarget.getVehicle() != null && ride.maybeJoin(followTarget)) {
            // he got into a vehicle: she takes a seat (next frame, the branch above)
        } else if (ladder != null && ladderForWalk) {
            steerLadder();
        } else if (windowing) {
            steerWindowEntry();
        } else if (waitingForWay()) {
            idleWhileBlocked();
        } else {
            strolling = false;
            steerFollow();
        }
        if (!walking) {
            if (!strafing) {
                vars.justMoved = false;
            }
            return;
        }
        PathFindBehavior2 path = getPathFindBehavior2();
        PathFindBehavior2.BehaviorResult result = path.update();
        if (result == PathFindBehavior2.BehaviorResult.Working && !backing && !vars.aiming && !isClimbing() && stillTooLong(path)) {
            return;
        }
        if (result == PathFindBehavior2.BehaviorResult.Working && !windowing && !detour && !strolling && !fleeing
                && !backing && !vars.aiming && ladder == null && !forcing && !inFight() && !isClimbing()
                && (walkOrder || followTarget != null)) {
            tryWindowShortcut(path);
        }
        if (result == PathFindBehavior2.BehaviorResult.Succeeded) {
            onPathFinished();
        } else if (result == PathFindBehavior2.BehaviorResult.Failed) {
            onPathFailed();
        } else if (backing || vars.aiming) {
            // Walking with the bat up: the engine moves her only as far as the walking
            // animation goes, so that animation must be told which way she is going.
            // Keep the stride for a moment while a new route is worked out, or she flicks to idle.
            boolean onRoute = getPath2() != null && !path.stopping;
            pathlessSeconds = onRoute ? 0 : pathlessSeconds + frameSeconds();
            vars.justMoved = onRoute || (vars.justMoved && pathlessSeconds <= REPATH_GRACE_SECONDS);
            steerBackingAnimation(path);
            if (backing && getPath2() != null && backingGoesNowhere()) {   // once the route is found
                // Pressed against a wall, a fence or a zombie: pushing on wastes the moment.
                boxedSeconds = BOXED_SECONDS;
                backFailures++;
                stopPath(fightResult());
            }
        } else {
            vars.justMoved = shouldKeepWalking(path);
            if (fleeing || "retreating".equals(lastResult)) {
                vars.running = true;
            } else if (followTarget == null || inFight() || treating) {
                vars.running = wantRun && !strolling;
            }
            if (reloading || racking) {
                vars.running = false;        // a reload or rack stops on a run, as vanilla's do
            }
        }
    }

    private void onPathFinished() {
        if (detour) {
            // Out of the door: on along the way she was going.
            detour = false;
            stillNudges = 0;
            System.out.println("[LLMNPC] out by the door; on to " + (int) detourX + "," + (int) detourY);
            if (followTarget != null && !walkOrder) requestFollowPath();
            else getPathFindBehavior2().pathToLocationF(detourX, detourY, detourZ);
            return;
        }
        if (ladder != null && ladderPhase == 0) {
            stopPath(ladderForWalk ? "walking" : "following");
            ladderPhase = 1;
            return;
        }
        if (forcing) {
            stopPath("forcing");
            return;
        }
        if (strolling) {
            strolling = false;
            stopPath("blocked");
            return;
        }
        if (windowing && windowPhase == 0) {
            stopPath("window");
            windowPhase = 1;            // beside it: open it next
            windowSeconds = 0;
            return;
        }
        failures = 0;
        if (backing) {
            backFailures = 0;
        }
        if (care.walking() && !fleeing && !inFight() && !treating) {
            care.pathFinished();
            stopPath(lastResult);
            return;
        }
        if (jobs.walking() && !fleeing && !inFight() && !treating) {
            jobs.pathFinished();
            stopPath(lastResult);
            return;
        }
        if (fleeing || treating) {
            stopPath(lastResult);
        } else if (inFight()) {
            stopPath(fightResult());
        } else if (patrolWalking) {
            patrolWalking = false;
            stopPath(lastResult);
        } else if (followTarget == null) {
            if (walkOrder && endedOutsideGoalBuilding()) {
                // The engine's path ends as near as it gets: outside a shut house that was "arrived" (2026-11-27,
                // "let's get inside": she stood by the wall). Counted as no way in: the windows next, as a failure.
                System.out.println("[LLMNPC] walk ended outside the building it was going into: no way in yet");
                onPathFailed();
                return;
            }
            walkOrder = false;
            stopPath("arrived");
            setPost();
            faceView();
        } else if (DistTo(followTarget) > FOLLOW_STOP_TILES) {
            requestFollowPath();   // Stopping here would drop her to idle mid-stride.
        } else {
            stopPath("following");
        }
    }

    /**
     * While the engine re-paths to a moving target, the path is briefly null.
     * Dropping justMoved then would flick her to idle mid-stride, so carry the
     * stride through a short gap. The engine moves her straight ahead meanwhile.
     */
    private boolean shouldKeepWalking(PathFindBehavior2 path) {
        if (getPath2() != null) {
            pathlessSeconds = 0;
            // Each re-path to a moving target restarts the engine's turn-on-the-
            // spot check, which made her stop mid-stride. Only a real stop counts.
            return path.shouldBeMoving() || (followTarget != null && !path.stopping);
        }
        boolean wasMoving = vars.justMoved;
        pathlessSeconds += frameSeconds();
        boolean running = fleeing || breakingContact;
        boolean carry = wasMoving && (followTarget != null || running)
            && pathlessSeconds <= (running ? RUN_GRACE_SECONDS : REPATH_GRACE_SECONDS);
        if (wasMoving && !carry) {
            stalls++;
        }
        return carry;
    }

/** The engine only lands a swing for a local player, and she is not one. */
    @Override
    public void OnAnimEvent(AnimLayer sender, AnimationTrack track, AnimEvent event) {
        if (forcing && "ForceOpenAttempt".equals(event.eventName)) {
            String outcome = forceAttempt();
            System.out.println("[LLMNPC] force open attempt: " + outcome);
            if (outcome.equals("success")) {
                // Vanilla single player leaves the opening to the state's later anim events; ending her
                // forcing at once skipped them, so "pried it open" left it locked (2026-11-14). Open it
                // here, as vanilla's server path does, and report what really happened.
                IsoObject target = forceTarget;
                if (target instanceof zombie.iso.objects.IForceablePortal portal && portal.isLocked()) {
                    portal.forceOpen(this);
                }
                zombie.ai.states.ForceOpenState.instance().forceSucceeded(this);
                boolean open = !(target instanceof zombie.iso.objects.IForceablePortal portal2) || !portal2.isLocked();
                endForce(open ? "forced" : "force_failed");
            } else if (outcome.equals("fail")) {
                zombie.ai.states.ForceOpenState.instance().forceStopped(this);
                endForce("force_failed");
            }
        }
        jobs.onAnimEvent(event.eventName);
        hitting = "AttackCollisionCheck".equals(event.eventName);
        if (hitting && isDoShove() && isAimAtFloor()) {
            setShoveStompAnim(true);  // the engine only marks a local player's stomp, or it does no damage
        }
        try {
            super.OnAnimEvent(sender, track, event);
        } finally {
            hitting = false;
        }
    }

    @Override
    public boolean isLocalPlayer() {
        return hitting;
    }

    private double lastUpdateHours = -1;

    @Override
    public void update() {
        if (!PRESENT.contains(this)) PRESENT.add(this);
        PRESENT.removeIf(other -> other != this && (other.isDead() || other.getCurrentSquare() == null));
        // Not updated while her area was unloaded (the player far off): a job she was on catches up.
        double nowHours = GameTime.getInstance().getWorldAgeHours();
        if (lastUpdateHours >= 0 && nowHours - lastUpdateHours > 0.25 && jobs.busy()) {
            try {
                jobs.catchUp(nowHours - lastUpdateHours);
            } catch (RuntimeException exc) {
                System.out.println("[LLMNPC] job catch-up failed: " + exc);
            }
        }
        lastUpdateHours = nowHours;
        watchHighlight();
        if (getHealth() <= 0f || getBodyDamage() != null && getBodyDamage().getHealth() < HEALTH_FLOOR) {
            keepAlive("health floor");
        }
        // One bubble line, so each part of a line being spoken replaces the last.
        if (getChatElement().getMaxChatLines() != 1) {
            getChatElement().setMaxChatLines(1);
        }
        // A little quicker than a default character: she turns about twice as fast, and
        // knows enough Nimble to walk backwards with the bat up at a useful pace.
        turnDeltaNormal = TURN_WALKING;
        turnDeltaRunning = TURN_RUNNING;
        turnDeltaSprinting = TURN_RUNNING;
        if (getPerkLevel(PerkFactory.Perks.Nimble) < NIMBLE_LEVEL) {
            setPerkLevelDebug(PerkFactory.Perks.Nimble, NIMBLE_LEVEL);
        }
        if (vars.initiateAttack && (!isAttackStarted() || isCurrentState(SwipeStatePlayer.instance()))) {
            vars.initiateAttack = false;
        }
        try {
            if (!isDead()) {
                drive();
            }
        } catch (RuntimeException exc) {
            // A broken body must never take the game down with it.
            lastError = exc.toString();
            System.out.println("[LLMNPC] drive failed: " + exc);
            walking = false;
        }
        endStuckHit();
        // She shares the user's reticle, and the engine would reset it to "not aiming".
        // (On her own slot this is her own reticle, and keeping its mode is harmless.)
        IsoReticle reticle = IsoReticle.getInstance(getIndex());
        IsoReticleMode userMode = reticle == null ? null : reticle.getTargetReticleMode();
        super.update();
        try {
            care.holdNeedsWhileHeSleeps();
        } catch (RuntimeException exc) {
            System.out.println("[LLMNPC] holding her needs failed: " + exc);
        }
        if (reticle != null) {
            reticle.setTargetReticleMode(userMode);
        }
        // Running to get clear, she sprints, as a player would; it costs endurance as it does them.
        // The engine clears sprinting at the start of each update, so it is set again after.
        if ((breakingContact || fleeing) && walking && !isDead()) {
            setSprinting(true);
        }
    }
}
