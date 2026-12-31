package llmnpc;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import llmnpc.brain.Brain;
import llmnpc.brain.Card;
import llmnpc.brain.Conditions;
import llmnpc.brain.Life;
import llmnpc.brain.Lore;
import llmnpc.brain.FrameRecorder;
import llmnpc.brain.DecisionLog;
import llmnpc.brain.Llm;
import llmnpc.brain.Log;
import llmnpc.brain.MiniLM;
import llmnpc.brain.Narrator;
import llmnpc.brain.NativeBody;
import llmnpc.brain.Places;
import llmnpc.brain.Py;
import me.zed_0xff.zombie_buddy.Exposer;

/**
 * The brain inside the game (2026-11-08: players never run anything in a terminal). The Lua
 * bridge hands over the state text and the player's lines and runs the command lines it gets
 * back, the same protocol the Python brain used through files; the brain runs on its own thread,
 * so a slow model never stalls the game. All game objects stay on the game thread (in Lua).
 */
@Exposer.LuaClass
public final class BrainLink {
    private BrainLink() {}

    static final double LOOP_S = 0.1;
    static final String DEFAULT_BACKUP = "deepseek/deepseek-v4.1-flash";   // as in LLMNPC_Options.lua
    private static volatile String state;
    private static final List<String> chat = Collections.synchronizedList(new ArrayList<>());
    private static volatile List<String> commands = List.of();
    private static volatile boolean running;
    private static volatile String status = "stopped";

    /** What she is doing now and next (Executor.nowLines), for his view of her schedule (LLMNPC_Schedule). */
    public static String doingNow() {
        return llmnpc.brain.Brain.nowLines;
    }
    private static Thread thread;
    private static volatile Brain current;
    private static MiniLM meaning;   // loaded once per game launch: 90 MB

    /** The meaning model (null when absent; ready() once loaded): her recipe finder uses it too. */
    static MiniLM meaning() {
        return meaning;
    }
    private static volatile String npcName;
    private static volatile String packCard = "";

    /** The card of the character mod in this game ("amy"), used when the options name no card. From Lua, before start. */
    public static void defaultCard(String id) {
        packCard = id == null ? "" : id.trim().toLowerCase();
    }
    private static FrameRecorder recorder;   // "Record sessions" in the options

    /** Text to hex as UTF-8 bytes, for the bridge: Kahlua's string.byte gives whole UTF-16 characters, so
     * Chinese typed or spoken came out as broken bytes (2026-11-14). */
    public static String toHex(String text) {
        return llmnpc.brain.NativeBody.toHex(text == null ? "" : text);
    }

    /** Hex of UTF-8 bytes back to text, for the bridge; "" when it is not hex. */
    public static String fromHex(String text) {
        try {
            return llmnpc.brain.NativeBody.fromHex(text == null ? "" : text);
        } catch (RuntimeException exc) {
            return "";
        }
    }

    /** Her "home" place as "x,y,z" (where she goes back to after being left down); "" when none. */
    public static String homeSpot() {
        Brain brain = current;
        if (brain == null) return "";
        try {
            var home = brain.interp.anchors.findByName("home");
            if (home == null) return "";
            double[] c = home.center();
            return String.format(java.util.Locale.ROOT, "%.1f,%.1f,%d", c[0], c[1], home.z);
        } catch (RuntimeException exc) {
            return "";
        }
    }

    /** Called by the bridge each time it writes the state. */
    public static void setState(String text) {
        state = text;
    }

    /** A line the player typed, "<number> <hex text> [<hex pointing>]". */
    public static void addChat(String line) {
        synchronized (chat) {
            chat.add(line);
            while (chat.size() > 8) chat.remove(0);
        }
    }

    /** The last few command lines, newline-separated, "<number> <command>". */
    public static String commands() {
        return String.join("\n", commands);
    }

    public static String status() {
        return status;
    }

    /** How much she talks, changed in play. */
    public static void setTalkativeness(String name) {
        Brain brain = current;
        if (brain != null) brain.setTalkativeness(name);
    }

    /** Why her brain gets no answers, in words for the player ("the API key was refused"); "" while it does. */
    public static String trouble() {
        Brain brain = current;
        // No key at all: said at the start too, but that note is gone before the world has faded in.
        if (brain == null) return "no key".equals(status) ? "no API key is set" : "";
        return brain.llmTrouble;
    }

    /** Tests only: her recent talk, events and count of failed steps are cleared, so a staged scene starts clean. */
    public static void freshTalk() {
        Brain brain = current;
        if (brain != null) brain.testFresh = true;
    }

    /** "Record sessions" ticked or unticked in game: a trace starts or stops at once. */
    public static void setRecording(boolean on) {
        FrameRecorder r = recorder;
        if (r != null) r.setOn(on);
    }

    /** The game saved (Lua OnSave): her memory goes into the save folder with the world. */
    public static void saveWithWorld() {
        Brain brain = current;
        if (brain != null) brain.saveWithWorld();
    }

    /** Her name, from the character card. */
    /** A card shipped by a character mod: media/llmnpc/cards/<id>.json of whichever enabled mod has it. */
    private static Card shippedCard(String id) {
        try {
            String rel = "media/llmnpc/cards/" + id + ".json";
            String found = zombie.ZomboidFileSystem.instance.getString(rel);
            File file = new File(found);
            return file.isFile() ? Card.load(file) : null;
        } catch (RuntimeException e) {
            Log.warn("link", "looking for the card " + id + ": " + e);
            return null;
        }
    }

    public static String npcName() {
        return npcName;
    }

    public static boolean isRunning() {
        return running;
    }

    /**
     * Starts the brain for this save, replacing any brain left from an earlier load. Returns "" when
     * started, or why not. settings: "name=value" lines from the options (LLMNPC_Options.text):
     * profile, talk, card, endpoint, model, fallback, reasoning, fastest, heartbeat, temperature,
     * timeout, record. The key comes on its own and is never logged.
     */
    /** Every building of the map as {x, y, its room names}, from the game's own map data (Places). */
    static List<Object[]> mapBuildings() {
        List<Object[]> out = new ArrayList<>();
        var world = zombie.iso.IsoWorld.instance;
        var grid = world == null ? null : world.getMetaGrid();
        var defs = grid == null ? null : grid.getBuildings();
        for (int i = 0; defs != null && i < defs.size(); i++) {
            var def = defs.get(i);
            List<String> rooms = new ArrayList<>();
            var list = def.getRooms();
            for (int r = 0; list != null && r < list.size(); r++) {
                String name = list.get(r).getName();
                if (name != null && !rooms.contains(name)) rooms.add(name);
            }
            out.add(new Object[]{(def.getX() + def.getX2()) / 2.0, (def.getY() + def.getY2()) / 2.0, rooms});
        }
        return out;
    }

    public static synchronized String start(String apiKey, String settings) {
        Map<String, String> s = NativeBody.parseState(settings == null ? "" : settings);
        String baseUrl = s.getOrDefault("endpoint", "https://openrouter.ai/api/v1").trim();
        String model = s.getOrDefault("model", "google/gemini-3-flash-preview").trim();
        String fallbackModel = s.getOrDefault("fallback", "");
        String profileId = s.getOrDefault("profile", "immersion");
        String talkativeness = s.getOrDefault("talk", "normal");
        String reasoning = s.getOrDefault("reasoning", "minimal");
        boolean fastest = !"false".equals(s.get("fastest"));
        String cardFile = s.getOrDefault("card", "");
        boolean record = "true".equals(s.get("record"));
        double heartbeat = number(s.get("heartbeat"), 25, 0, 600);
        double temperature = number(s.get("temperature"), 0.7, 0, 2);
        double timeout = number(s.get("timeout"), 15, 3, 120);
        String luaDir = zombie.ZomboidFileSystem.instance.getCacheDir() + File.separator + "Lua";
        String modDir = null;
        try {
            var mod = zombie.gameStates.ChooseGameInfo.getModDetails("LLMNPC");
            if (mod != null) modDir = mod.getVersionDir();
        } catch (RuntimeException exc) {
            Log.warn("link", "mod folder not found: " + exc);
        }
        stop();
        state = null;
        chat.clear();
        commands = List.of();
        if (apiKey == null) apiKey = "";
        if (apiKey.isBlank() && !isLocal(baseUrl)) {
            status = "no key";
            return "no API key: set one in Options, Mods, NextGen NPC";
        }
        try {
            Log.sink = line -> System.out.println(line);
            Llm.Client client = Llm.client(baseUrl, model, apiKey.trim(), timeout, 1000, temperature, reasoning, fastest);
            if (DEFAULT_BACKUP.equals(fallbackModel.trim()) && !Llm.isOpenRouter(baseUrl)) {
                Log.info("link", "no backup model: " + DEFAULT_BACKUP + " is OpenRouter's name for it, not this endpoint's");
                fallbackModel = "";
            }
            if (!fallbackModel.isBlank()) {
                client = new Llm.Fallback(client,
                    Llm.client(baseUrl, fallbackModel.trim(), apiKey.trim(), timeout, 1000, temperature, "none", false));
            }
            File lua = new File(luaDir);
            File llmnpc = new File(lua, "llmnpc");
            if (meaning == null && modDir != null && !modDir.isBlank()) {
                File folder = new File(modDir, "media/llmnpc/minilm");
                if (new File(folder, "weights.bin").exists()) meaning = new MiniLM().loadInBackground(folder);
            }
            // Who she is: the player's card from Zomboid/Lua/llmnpc/cards, else the one the mod ships.
            Card card = null;
            if (cardFile != null && !cardFile.isBlank()) {
                String name = cardFile.trim().endsWith(".json") ? cardFile.trim() : cardFile.trim() + ".json";
                // a file name in the cards folder, nothing else
                boolean plain = !name.contains("/") && !name.contains("\\") && !name.contains("..") && !name.contains(":");
                card = plain ? Card.load(new File(new File(llmnpc, "cards"), name)) : null;
                // A character mod's own card can be named there too (two character mods on: the one to play).
                if (card == null) card = shippedCard(name.substring(0, name.length() - 5).toLowerCase());
                if (card == null) Log.warn("link", "character card " + name + " not found in " + new File(llmnpc, "cards") + " or in a character mod");
            }
            if (card == null && !packCard.isEmpty()) card = shippedCard(packCard);
            if (card == null) return "no character: enable a character mod, such as NextGen NPC - Amy, or name a card in the options";
            Narrator.Profile profile = Narrator.Profile.load(profileId);
            if (card != null) profile = card.apply(profile);
            // What a local knows of Knox Country, and the news by date (Lore); a survivor's, not the gamer profile's.
            Lore.active = modDir != null && profileId.equals("immersion")
                ? Lore.load(new File(modDir, "media/llmnpc/lore/knox.json")) : null;
            if (Lore.active != null) profile = Lore.active.apply(profile);
            Places.active = null;
            try {
                if (card != null && !card.knowsTowns.isEmpty()) {
                    Places.active = Places.build(mapBuildings(), Lore.active, card.knowsTowns);
                }
            } catch (RuntimeException e) {
                Log.warn("link", "could not read the map's places: " + e);
            }
            npcName = card.name;
            Conditions.selfName = npcName.toLowerCase();
            // The game runs in another language: she speaks it from her first word (TxtNarrator: then in his).
            String speak = s.getOrDefault("speak", "");
            if (!speak.isEmpty()) profile = new Narrator.Profile(profile.id, profile.label, profile.persona
                + "\nThe player's game is in " + speak + ": until he has said something himself, speak " + speak + ".",
                profile.troubleLine, profile.traits);
            NativeBody.Transport transport = new LinkTransport();
            // Always in place, writing only while "Record sessions" is ticked (setRecording, live).
            recorder = new FrameRecorder(lua, BrainLink::now);
            transport = recorder.wrap(transport);
            client = recorder.wrap(client);
            recorder.setOn(record);
            NativeBody body = new NativeBody(transport, npcName, BrainLink::now);
            body.hearFromStart();
            Brain brain = new Brain(body, client, new DecisionLog(new File(llmnpc, "logs")), profile, npcName, heartbeat,
                BrainLink::now, null, null, new File(llmnpc, "anchors"), true, meaning, talkativeness);
            brain.useWorld(() -> new File(zombie.ZomboidFileSystem.instance.getCurrentSaveDir(), "llmnpc"));
            // what she makes up about her own life is kept with each world; her card's facts are the same in all (Life)
            brain.story = card != null ? card.background : "";
            // The card's name is only a name: never a path out of the life folder.
            String lifeName = npcName.replaceAll("[^\\p{L}\\p{N} _-]", "_").strip();
            if (lifeName.isEmpty() || lifeName.length() > 60) lifeName = "character-" + Integer.toHexString(npcName.hashCode());
            brain.life = new Life(new File(new File(llmnpc, "life"), lifeName + ".txt"), card != null ? card.life : null);
            current = brain;
            running = true;
            status = "running";
            thread = new Thread(() -> loop(brain), "llmnpc-brain");
            thread.setDaemon(true);
            thread.start();
            Log.info("link", "brain started: " + model + " at " + baseUrl + ", profile " + profileId + ", talkativeness " + talkativeness);
            return "";
        } catch (RuntimeException exc) {
            status = "error: " + exc;
            Log.error("link", "brain did not start: " + exc);
            return "the brain did not start: " + exc.getMessage();
        }
    }

    static double number(String text, double dflt, double low, double high) {
        try {
            return Math.max(low, Math.min(high, Double.parseDouble(text.trim())));
        } catch (RuntimeException e) {
            return dflt;
        }
    }

    /** A server on this machine (Ollama, LM Studio...) needs no key. */
    static boolean isLocal(String url) {
        String u = url.toLowerCase();
        return u.contains("://localhost") || u.contains("://127.") || u.contains("://[::1]") || u.contains("://0.0.0.0");
    }

    public static synchronized void stop() {
        running = false;
        if (recorder != null) {
            recorder.close();
            recorder = null;
        }
        if (thread != null) {
            thread.interrupt();
            thread = null;
        }
        status = "stopped";
    }

    static double now() {
        return System.nanoTime() / 1e9;
    }

    private static void loop(Brain brain) {
        long lastError = 0;
        while (running) {
            try {
                brain.step();
            } catch (Exception exc) {
                // A broken pass must not end her: log it now and then, and carry on.
                if (System.currentTimeMillis() - lastError > 5000) {
                    lastError = System.currentTimeMillis();
                    Log.error("link", "brain step failed: " + exc);
                    StackTraceElement[] stack = exc.getStackTrace();
                    for (int i = 0; i < Math.min(6, stack.length); i++) Log.error("link", "  at " + stack[i]);
                }
            }
            try {
                Thread.sleep((long) (LOOP_S * 1000));
            } catch (InterruptedException e) {
                break;
            }
        }
    }

    /** The bridge's side of the protocol, in memory. */
    static final class LinkTransport implements NativeBody.Transport {
        @Override
        public String readState() {
            return state;
        }

        @Override
        public List<String> readChat() {
            synchronized (chat) {
                return new ArrayList<>(chat);
            }
        }

        @Override
        public void writeCommands(List<String> lines) {
            commands = List.copyOf(lines);
        }

        @Override
        public void clear() {
            commands = List.of();
        }
    }
}
