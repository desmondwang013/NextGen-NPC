package llmnpc;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.security.ProtectionDomain;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.bytebuddy.jar.asm.ClassReader;
import net.bytebuddy.jar.asm.ClassVisitor;
import net.bytebuddy.jar.asm.ClassWriter;
import net.bytebuddy.jar.asm.MethodVisitor;
import net.bytebuddy.jar.asm.Opcodes;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.physics.WorldSimulation;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;

/**
 * Her own loaded piece of the world (2026-12-22: "passing her as a player to the world engine, and everything
 * else just still sees her as the current state of our current build").
 *
 * The game keeps the map in memory only around the players at this computer: one map area per player slot, and
 * every loop over them stops at the player count. She is on no list, so the ground under her went away with the
 * user. Here she gets the map area of slot 3, and a short list of world-engine methods (ENGINE) reads the player
 * count and the player list from this class in place of the game's: there the count reaches her slot and the list
 * holds her. Nothing else in the game is changed: the real count stays 1 and the real list does not hold her, so
 * the screen, the interface, sound, sleep, death, saving of players and other mods see one player, as before.
 * A method that is not in ENGINE behaves as it always did; that is what a missing entry costs.
 *
 * On unless the option is turned off (2026-12-22: a core point of the mod). With it off no game class is touched.
 */
public final class NpcWorld {
    /** The slot whose map area is hers. Local co-op players take 1 and 2; she never takes one of theirs. */
    static final int SLOT = 3;

    /**
     * Game class -> method -> how its reads are swapped ("*": every method of the class).
     *   engine  numPlayers -> NpcWorld.count(), players -> NpcWorld.players()   (the world around her runs)
     * and for her viewer (NpcView), added when it is first opened:
     *   view    numPlayers -> NpcView.count(), players -> NpcView.players()     (light, sight and culling for her slot)
     *   light   the same, and her slot stays counted once the lighting engine has worked for it (NpcView.lightCount)
     *   arg<n>  numPlayers -> NpcView.glCount(the method's int at local n)      (her slot's picture is a quarter)
     *   render  numPlayers -> NpcView.renderCount()                             (the same, on the drawing thread)
     *   humans  players -> NpcView.humans()                                     (who must not see her in slot 3)
     *   lua     players -> NpcView.luaPlayers()                                 (the same, except inside her pass)
     *   pass    NpcView.pass() called before the game's UIManager.resize()      (her picture is drawn there)
     * and in LightingJNI.updatePlayer the call calculateVisionCone(player) -> NpcView.cone(player).
     */
    private static final Map<String, Map<String, String>> SWAPS = new java.util.concurrent.ConcurrentHashMap<>();

    static void swap(String owner, String mode, String... methods) {
        Map<String, String> of = SWAPS.computeIfAbsent(owner, k -> new java.util.concurrent.ConcurrentHashMap<>());
        for (String method : methods) of.put(method, mode);
    }

    static {
        // Which chunk and square is at a place, connecting new squares, saving the loaded chunks. Not
        // updateInternal: its per-player step leaves "the current player" set to the last one, so hers is done
        // in tick() below, which puts the user back.
        swap("zombie/iso/IsoCell", "engine", "getChunkForGridSquare", "getChunk", "getChunkIsCorrupt",
            "ConnectNewSquare", "getGridSquare", "save", "isInChunkMap");
        // Chunks arriving from the loader are handed to every player's area.
        swap("zombie/iso/IsoChunkMap", "engine", "*");
        swap("zombie/iso/IsoChunk", "engine", "loadInMainThread");
        // "Is this on loaded ground", and how near the nearest player is (how fully a thing is simulated).
        swap("zombie/iso/IsoMovingObject", "engine", "isInLoadedArea", "distToNearestCamCharacter");
        swap("zombie/MovingObjectUpdateScheduler", "engine", "getUpdateSchedulerSimulationLevelForObject");
        // Zombies become real in the loaded areas.
        swap("zombie/popman/LoadedAreas", "engine", "set");
        // Per loaded chunk: sounds, loot respawn, erosion; lights and heat count when inside a loaded area.
        swap("zombie/WorldSoundManager", "engine", "update");
        swap("zombie/LootRespawn", "engine", "update");
        swap("zombie/erosion/ErosionMain", "engine", "updateMapNow");
        swap("zombie/iso/IsoLightSource", "engine", "isInBounds");
        swap("zombie/iso/IsoHeatSource", "engine", "isInBounds");
    }

    static final IsoPlayer[] VIEW = new IsoPlayer[4];
    private static volatile NpcBody joined;
    private static volatile IsoCell joinedCell;
    private static boolean installed, broken, settled;
    private static final List<String> swapped = new ArrayList<>();

    private NpcWorld() {
    }

    /** Read by the ENGINE methods in place of IsoPlayer.numPlayers. */
    public static int count() {
        int humans = IsoPlayer.numPlayers;
        return humans <= SLOT && hers() ? SLOT + 1 : humans;
    }

    /** Read by the ENGINE methods in place of IsoPlayer.players. */
    public static IsoPlayer[] players() {
        return hers() ? VIEW : IsoPlayer.players;
    }

    private static boolean hers() {
        IsoCell cell = joinedCell;
        return cell != null && IsoWorld.instance != null && IsoWorld.instance.currentCell == cell;
    }

    /**
     * Called by the bridge every tick, on the game's main thread: "off", "joining", "in". Joins when wanted, then
     * does for her area what the game does for each player's every frame: it follows her, and its chunks update.
     */
    public static String tick(NpcBody body, boolean wanted) {
        try {
            IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
            IsoPlayer inSlot = IsoPlayer.players[SLOT];
            boolean taken = inSlot != null && inSlot != body;      // a fourth person at this computer (her viewer puts HER there)
            // Not left when she reads as dead: she never dies, and without her area nothing would bring her back.
            if (joined != null && (joined != body || joinedCell != cell || taken || !wanted)) {
                NpcView.close("her area is given up");
                leave(joinedCell == cell && !taken);
            }
            if (!wanted || broken || cell == null || taken || IsoPlayer.numPlayers > SLOT) {
                return "off";
            }
            if (joined == null) {
                if (!install()) return "off";
                join(body, cell);
                return "joining";
            }
            for (int n = 0; n < SLOT; n++) VIEW[n] = IsoPlayer.players[n];
            IsoChunkMap map = cell.chunkMap[SLOT];
            // A long jump (she catches up with him, a test moves her): the game's own step for that also moves the
            // slot's lighting, which her slot does not have ("state is null", 2026-12-22). Her area is loaded anew
            // round where she is now; the bridge puts her back on her square when the ground is there.
            int far = IsoChunkMap.chunkGridWidth - 3;
            if (Math.abs((int) (body.getX() / 8.0f) - map.worldX) >= far || Math.abs((int) (body.getY() / 8.0f) - map.worldY) >= far) {
                join(body, cell);
                return "joining";
            }
            IsoPlayer was = IsoPlayer.getInstance();
            IsoGameCharacter camera = IsoCamera.getCameraCharacter();
            try {
                IsoPlayer.setInstance(body);
                if (IsoWorld.instance.doChunkMapUpdate) map.ProcessChunkPos(body);
                map.update();
                if (!settled) {
                    map.calculateZExtentsForChunkMap();
                    settled = true;
                }
            } finally {
                IsoPlayer.setInstance(was);
                if (camera != null) IsoCamera.setCameraCharacter(camera);
            }
            NpcView.keepSlot(body);
            return "in";
        } catch (Throwable exc) {
            broken = true;
            System.out.println("[LLMNPC] her own area failed, off for this session: " + exc);
            exc.printStackTrace(System.out);
            try {
                leave(true);
            } catch (Throwable ignored) {
            }
            return "off";
        }
    }

    /** The game's own steps for a joining co-op player's map area (zombie.util.AddCoopPlayer), without the parts
     *  for a person: no zombies cleared around her, no interface, no "player created" event. */
    private static void join(NpcBody body, IsoCell cell) {
        IsoChunkMap map = cell.chunkMap[SLOT];
        int wx = (int) (body.getX() / 8.0f);
        int wy = (int) (body.getY() / 8.0f);
        int half = IsoChunkMap.chunkGridWidth / 2;
        IsoChunkMap.bSettingChunk.lock();
        try {
            map.Unload();
            map.ignore = false;
            map.worldX = wx;
            map.worldY = wy;
            for (int n = 0; n < SLOT; n++) VIEW[n] = IsoPlayer.players[n];
            VIEW[SLOT] = body;
            joined = body;
            joinedCell = cell;
            settled = false;
            WorldSimulation.instance.activateChunkMap(SLOT);
            for (int x = wx - half; x < wx + half + 1; x++) {
                for (int y = wy - half; y < wy + half + 1; y++) {
                    if (!IsoWorld.instance.getMetaGrid().isValidChunk(x, y)) continue;
                    IsoChunk chunk = map.LoadChunkForLater(x, y, x - (wx - half), y - (wy - half));
                    if (chunk != null && chunk.loaded) cell.setCacheChunk(chunk, SLOT);
                }
            }
            map.SwapChunkBuffers();
        } finally {
            IsoChunkMap.bSettingChunk.unlock();
        }
        System.out.println("[LLMNPC] her own area: joined at chunk " + wx + "," + wy + " (" + swapped.size() + " engine methods)");
    }

    private static void leave(boolean unload) {
        IsoCell cell = joinedCell;
        joined = null;
        joinedCell = null;
        VIEW[SLOT] = null;
        if (unload && cell != null) {
            IsoChunkMap map = cell.chunkMap[SLOT];
            IsoChunkMap.bSettingChunk.lock();
            try {
                map.Unload();
                map.ignore = !NpcView.slotLit();     // an empty area, not none: see NpcView.lightCount
            } finally {
                IsoChunkMap.bSettingChunk.unlock();
            }
        }
        System.out.println("[LLMNPC] her own area: left");
    }

    /** For tests: "in slot=3 count=4 real=1 listed=false map=on at=1234,5678 swapped=17". */
    public static String state() {
        IsoCell cell = IsoWorld.instance == null ? null : IsoWorld.instance.currentCell;
        IsoChunkMap map = cell == null ? null : cell.chunkMap[SLOT];
        return (joined != null ? "in" : broken ? "broken" : "off") + " count=" + count() + " real=" + IsoPlayer.numPlayers
            + " listed=" + (IsoPlayer.players[SLOT] != null) + " map=" + (map == null ? "none" : map.ignore ? "off" : "on")
            + (map == null ? "" : " at=" + map.worldX + "," + map.worldY) + " swapped=" + swapped.size();
    }

    /** The methods whose reads were swapped, for the log and the tests. */
    public static String swappedMethods() {
        synchronized (swapped) {
            return String.join(" | ", swapped);
        }
    }

    // ---- the swap ----

    private static Instrumentation tools;

    private static boolean install() {
        if (installed) return true;
        if (broken) return false;
        try {
            Field held = Class.forName("me.zed_0xff.zombie_buddy.Loader").getDeclaredField("g_instrumentation");
            held.setAccessible(true);
            tools = (Instrumentation) held.get(null);
            if (tools == null || !tools.isRetransformClassesSupported()) {
                throw new IllegalStateException("the game's classes cannot be changed after loading here");
            }
            tools.addTransformer(new Swap(), true);
            int wantedClasses = SWAPS.size();
            apply(SWAPS.keySet());
            long done;
            synchronized (swapped) {
                done = swapped.stream().map(s -> s.substring(0, s.indexOf('.'))).distinct().count();
            }
            if (done < wantedClasses) {
                throw new IllegalStateException("only " + done + " of " + wantedClasses + " engine classes were changed");
            }
            installed = true;
            System.out.println("[LLMNPC] her own area: engine reads swapped in " + swappedMethods());
            return true;
        } catch (Throwable exc) {
            broken = true;
            System.out.println("[LLMNPC] her own area cannot be set up, off for this session: " + exc);
            return false;
        }
    }

    /** The game classes named are changed again from their own code, by what SWAPS says now. */
    static void apply(java.util.Collection<String> owners) throws Exception {
        ClassLoader game = IsoPlayer.class.getClassLoader();
        List<Class<?>> classes = new ArrayList<>();
        for (String name : owners) classes.add(Class.forName(name.replace('/', '.'), false, game));
        tools.retransformClasses(classes.toArray(new Class<?>[0]));
    }

    /** More swaps after the first ones (her viewer; tests trying one more method): "ok" or why not. */
    public static String swapMore(String owner, String mode, String... methods) {
        try {
            if (!install()) return "her own area is not set up";
            swap(owner, mode, methods);
            apply(List.of(owner));
            return "ok";
        } catch (Throwable exc) {
            return String.valueOf(exc);
        }
    }

    /** She has her own area in the world that is loaded now. */
    static boolean joinedNow() {
        return hers();
    }

    /** The swaps of SWAPS, written into a game class. Each keeps the stack as it was (a field read becomes a call
     *  that leaves the same kind of value; the added call takes and leaves nothing), so nothing else in a method
     *  changes and no frames are recomputed. */
    private static final class Swap implements ClassFileTransformer {
        private static final String PLAYER = "zombie/characters/IsoPlayer";
        private static final String ARRAY = "()[Lzombie/characters/IsoPlayer;";
        private static final String VIEWER = "llmnpc/NpcView";

        @Override
        public byte[] transform(ClassLoader loader, String name, Class<?> redefined, ProtectionDomain domain, byte[] bytes) {
            Map<String, String> methods = name == null ? null : SWAPS.get(name);
            if (methods == null) return null;
            try {
                String shortName = name.substring(name.lastIndexOf('/') + 1);
                List<String> found = new ArrayList<>();
                ClassReader reader = new ClassReader(bytes);
                ClassWriter writer = new ClassWriter(reader, 0);
                reader.accept(new ClassVisitor(Opcodes.ASM9, writer) {
                    @Override
                    public MethodVisitor visitMethod(int access, String method, String desc, String signature, String[] exceptions) {
                        MethodVisitor next = super.visitMethod(access, method, desc, signature, exceptions);
                        String mode = methods.containsKey(method) ? methods.get(method) : methods.get("*");
                        if (mode == null) return next;
                        String entry = shortName + "." + method;
                        return new MethodVisitor(Opcodes.ASM9, next) {
                            private void done() {
                                if (!found.contains(entry)) found.add(entry);
                            }

                            @Override
                            public void visitFieldInsn(int opcode, String owner, String field, String fieldDesc) {
                                boolean count = opcode == Opcodes.GETSTATIC && owner.equals(PLAYER) && field.equals("numPlayers");
                                boolean list = opcode == Opcodes.GETSTATIC && owner.equals(PLAYER) && field.equals("players");
                                if (count && mode.equals("engine")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, "llmnpc/NpcWorld", "count", "()I", false);
                                } else if (list && mode.equals("engine")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, "llmnpc/NpcWorld", "players", ARRAY, false);
                                } else if (count && mode.equals("view")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "count", "()I", false);
                                } else if (count && mode.equals("light")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "lightCount", "()I", false);
                                } else if (list && (mode.equals("view") || mode.equals("light"))) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "players", ARRAY, false);
                                } else if (count && mode.startsWith("arg")) {
                                    super.visitVarInsn(Opcodes.ILOAD, Integer.parseInt(mode.substring(3)));
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "glCount", "(I)I", false);
                                } else if (count && mode.equals("render")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "renderCount", "()I", false);
                                } else if (list && mode.equals("humans")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "humans", ARRAY, false);
                                } else if (list && mode.equals("lua")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "luaPlayers", ARRAY, false);
                                } else {
                                    super.visitFieldInsn(opcode, owner, field, fieldDesc);
                                    return;
                                }
                                done();
                            }

                            @Override
                            public void visitMethodInsn(int opcode, String owner, String called, String calledDesc, boolean isInterface) {
                                if (mode.equals("pass") && opcode == Opcodes.INVOKESTATIC && owner.equals("zombie/ui/UIManager")
                                        && called.equals("resize")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "pass", "()V", false);
                                    done();
                                }
                                // How wide a slot's player sees (the lighting engine is told once a frame): hers is
                                // asked of the viewer, which also keeps her out of the game's one shared, smoothed value.
                                if (opcode == Opcodes.INVOKESTATIC && owner.equals("zombie/iso/LightingJNI")
                                        && called.equals("calculateVisionCone") && method.equals("updatePlayer")) {
                                    super.visitMethodInsn(Opcodes.INVOKESTATIC, VIEWER, "cone", calledDesc, false);
                                    done();
                                    return;
                                }
                                super.visitMethodInsn(opcode, owner, called, calledDesc, isInterface);
                            }

                            @Override
                            public void visitMaxs(int stack, int locals) {
                                super.visitMaxs(stack + 1, locals);
                            }
                        };
                    }
                }, 0);
                synchronized (swapped) {
                    for (String entry : found) if (!swapped.contains(entry)) swapped.add(entry);
                }
                return writer.toByteArray();
            } catch (Throwable exc) {
                System.out.println("[LLMNPC] her own area: could not change " + name + ": " + exc);
                return null;
            }
        }
    }
}
