package llmnpc;

import zombie.GameTime;
import zombie.IndieGL;
import zombie.characters.IsoGameCharacter;
import zombie.characters.IsoPlayer;
import zombie.core.Core;
import zombie.core.SpriteRenderer;
import zombie.core.opengl.RenderSettings;
import zombie.core.skinnedmodel.model.ModelOutlines;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;
import zombie.core.SceneShaderStore;
import zombie.core.opengl.Shader;
import zombie.core.textures.Texture;
import zombie.core.textures.TextureDraw;
import zombie.core.textures.TextureFBO;
import zombie.iso.IsoCamera;
import zombie.iso.IsoCell;
import zombie.iso.IsoChunk;
import zombie.iso.IsoChunkMap;
import zombie.iso.IsoWorld;
import zombie.iso.LosUtil;
import zombie.iso.sprite.IsoSprite;

/**
 * A live picture of her, wherever she is (2026-12-22: "a helper that can see her even she's away... borrow the
 * code of split screen, but render a smaller window (draggable) with moderately lesser resolution").
 *
 * The game can draw the world once per player slot: that is split screen. Her own area (NpcWorld) is the map of
 * slot 3, so while the viewer is open the game draws one more picture, for slot 3, with her as its camera:
 *   - her body sits in IsoPlayer.players[3] (the drawing code reads the player of a slot in countless places);
 *     the player COUNT stays what it is, so the game still has one player and one full-screen view;
 *   - slot 3's picture is the fourth quarter of the game's offscreen buffer, half the screen each way (the
 *     "arg" and "render" swaps: for slot 3 the size functions answer as with four players, for his slot as ever);
 *   - her pass is drawn after his picture has been copied to the screen (the "pass" swap, before the interface is
 *     drawn), so the quarter it overwrites is not needed any more; that quarter is then copied into a texture of
 *     our own (Copy, on the drawing thread), and the Lua window (LLMNPC_View) draws that texture as its inside,
 *     through the game's screen shader for slot 3, which is what gives a picture its daylight and colour;
 *   - light and sight are computed for her slot (the "view" swaps), so the picture shows what she can see;
 *   - the doors where a fourth player would be noticed are shut ("humans", "lua"): the screen copy, the camera
 *     update of a paused game, and Lua's getSpecificPlayer(3) outside her own pass.
 * Nothing here is touched until the viewer is first opened. A failure closes it and leaves it closed.
 */
public final class NpcView {
    private static final int SLOT = NpcWorld.SLOT;
    private static final IsoPlayer[] HUMANS = new IsoPlayer[4];

    private static volatile boolean open;
    private static volatile boolean hidden;     // the window is closed, her slot is kept (see close)
    private static volatile NpcBody her;
    private static volatile boolean inPass;
    private static boolean swapsDone;
    private static boolean broken;
    private static int closing;
    private static volatile float sight = 324.0f;   // her field of view for the lighting engine: the game's own widest (a driver's)
    private static int settle;         // frames until the lighting engine is told where her area is
    private static int settleTries;
    private static volatile int rx, ry, rw, rh;
    private static volatile Texture picture;
    private static int pictureW, pictureH;
    private static final Copy COPY = new Copy();
    private static float zoom = 1.0f;
    private static int every = 1;
    private static int frame;
    private static long passes;
    private static String why = "";

    private NpcView() {
    }

    // ---- read by the swapped game methods ----

    /** "view": the player count for light, sight and culling: her slot counts while the viewer is open. */
    public static int count() {
        int humans = IsoPlayer.numPlayers;
        return open && humans <= SLOT ? SLOT + 1 : humans;
    }

    public static IsoPlayer[] players() {
        return IsoPlayer.players;
    }

    // The world whose lighting engine has worked for her slot. From then on that engine wants the slot every frame:
    // left out, it computes nobody's sight any more and the human player's screen is black for good (2026-12-24;
    // 2026-12-26: he had used the viewer once, died, and his next character saw nothing). So in that world her slot is
    // counted for light even while she has no body or no area: the game takes a slot without a player as it is.
    private static volatile IsoCell litCell;

    /** "light": as count(), and her slot too once the lighting engine of this world has worked for it. */
    public static int lightCount() {
        return IsoPlayer.numPlayers <= SLOT && slotLit() ? SLOT + 1 : count();
    }

    static boolean slotLit() {
        IsoCell cell = litCell;
        return cell != null && IsoWorld.instance != null && IsoWorld.instance.currentCell == cell;
    }

    /** From NpcWorld, once her area is there: a new body of hers takes the slot again, with the window closed. */
    static void keepSlot(NpcBody body) {
        if (broken || !slotLit() || her == body || closing > 0) return;
        if ("ok".equals(open(body))) close("closed");
    }

    /** "arg": the count as the size of a slot's picture has it: slot 3 is a quarter of the screen. */
    public static int glCount(int slot) {
        return slot == SLOT && her != null ? SLOT + 1 : IsoPlayer.numPlayers;
    }

    /** "render": the same on the drawing thread, for the slot being drawn. */
    public static int renderCount() {
        return glCount(SpriteRenderer.instance.getRenderingPlayerIndex());
    }

    /** "humans": the players without her. */
    public static IsoPlayer[] humans() {
        IsoPlayer[] real = IsoPlayer.players;
        if (her == null || real[SLOT] != her) return real;
        HUMANS[0] = real[0];
        HUMANS[1] = real[1];
        HUMANS[2] = real[2];
        return HUMANS;
    }

    /** In LightingJNI.updatePlayer, for the game's calculateVisionCone: the viewer shows all round her, not only
     *  the cone in front of her (at night that is 18 degrees); the others get the game's own answer. The game's
     *  function smooths over one value shared by all players, so hers must not pass through it. */
    public static float cone(IsoGameCharacter character) {
        if (character == her && character != null) return sight;
        return zombie.iso.LightingJNI.calculateVisionCone(character);
    }

    /** "lua": the same, except while her picture is drawn (the game's own draw events ask for the slot's player). */
    public static IsoPlayer[] luaPlayers() {
        return inPass ? IsoPlayer.players : humans();
    }

    // ---- open and close ----

    public static String open(NpcBody body) {
        try {
            if (broken) return "the viewer failed earlier this session: " + why;
            if (open && her == body) {
                if (hidden) {
                    hidden = false;
                    relight();
                    settle = 3;
                    settleTries = 0;
                    System.out.println("[LLMNPC] her viewer: open again");
                }
                return "ok";
            }
            if (open && hidden && her != body) {    // another body of hers since the window was closed
                if (IsoPlayer.players[SLOT] == her) IsoPlayer.players[SLOT] = null;
                her = null;
                open = false;
                hidden = false;
            }
            if (!NpcWorld.joinedNow()) return "her own area is off";
            if (IsoPlayer.numPlayers > 1) return "only with one person at this computer";
            if (IsoPlayer.players[SLOT] != null && IsoPlayer.players[SLOT] != body) return "slot 4 is taken";
            if (Core.getInstance().getOffscreenBuffer() == null) return "the game draws without an offscreen buffer here";
            if (!swaps()) return "the game's drawing code could not be prepared: " + why;
            int w = Core.getInstance().getScreenWidth() / 2;
            int h = Core.getInstance().getScreenHeight() / 2;
            if (picture == null || pictureW != w || pictureH != h) {
                picture = new Texture(w, h, 19);        // as the game makes its own offscreen texture
                pictureW = w;
                pictureH = h;
            }
            her = body;
            closing = 0;
            IsoPlayer.players[SLOT] = body;
            Core.getInstance().offscreenBuffer.setZoomAndTargetZoom(SLOT, zoom);
            relight();
            settle = 3;
            settleTries = 0;
            hidden = false;
            open = true;
            litCell = IsoWorld.instance.currentCell;
            System.out.println("[LLMNPC] her viewer: open");
            return "ok";
        } catch (Throwable exc) {
            fail("open", exc);
            return "failed: " + exc;
        }
    }

    /** The window closed by the player ("closed") only stops her picture: her slot stays in the lighting engine.
     *  Once the engine has worked for her slot and the slot is then left out, the human player's sight is no
     *  longer computed wherever he next jumps or drives to: his screen stays black (found 2026-12-24; while her
     *  slot stays in, his sight is right everywhere). Any other reason takes her out of the slot, which the
     *  lighting engine goes on counting (lightCount). */
    public static String close(String reason) {
        if (!open && her == null) return "ok";
        if (open && "closed".equals(reason)) {
            if (!hidden) System.out.println("[LLMNPC] her viewer: window closed, her slot is kept");
            hidden = true;
            return "ok";
        }
        hidden = false;
        open = false;
        closing = 4;        // her last picture is still being drawn: she leaves the slot a few frames later
        System.out.println("[LLMNPC] her viewer: closed (" + reason + ")");
        return "ok";
    }

    private static void fail(String where, Throwable exc) {
        broken = true;
        why = where + ": " + exc;
        open = false;
        closing = 4;
        System.out.println("[LLMNPC] her viewer failed, off for this session: " + why);
        exc.printStackTrace(System.out);
    }

    /** The size of the window's inside, in screen pixels (nothing is drawn for a folded window). */
    public static void rect(int x, int y, int w, int h) {
        rx = x;
        ry = y;
        rw = w;
        rh = h;
    }

    public static String set(String key, float value) {
        if ("sight".equals(key)) { sight = value; return "sight=" + sight; }
        if ("zoom".equals(key)) {
            zoom = Math.max(0.5f, Math.min(2.5f, value));
            if (open) Core.getInstance().offscreenBuffer.setZoomAndTargetZoom(SLOT, zoom);
        } else if ("every".equals(key)) {
            every = Math.max(1, (int) value);
        } else {
            return "no such setting";
        }
        return "ok";
    }

    public static String state() {
        return (open ? (hidden ? "closed (her slot is kept)" : "open") : broken ? "broken (" + why + ")" : "closed") + " slot=" + (IsoPlayer.players[SLOT] != null)
            + " passes=" + passes + " rect=" + rx + "," + ry + " " + rw + "x" + rh + " zoom=" + zoom + " every=" + every;
    }

    /** Who shows in her picture. The game decides this in each local player's own update, which she does not
     *  have: she herself always shows, and the living things round her show when her slot could see their square. */
    private static void shown(NpcBody body) {
        try {
            body.setTargetAlpha(SLOT, 1.0f);
            for (zombie.iso.IsoMovingObject thing : IsoWorld.instance.currentCell.getObjectList()) {
                if (thing == body || !(thing instanceof IsoGameCharacter)) continue;
                if (Math.abs(thing.getX() - body.getX()) > 45f || Math.abs(thing.getY() - body.getY()) > 45f) continue;
                zombie.iso.IsoGridSquare square = thing.getCurrentSquare();
                // set just before her picture is drawn: the game's own update takes them out of it every frame
                if (square != null && square.isCouldSee(SLOT)) thing.setAlphaAndTarget(SLOT, 1.0f);
            }
        } catch (Throwable exc) {
            fail("who shows", exc);
        }
    }

    /** Her area may have moved while the viewer was closed, when the lighting engine keeps nothing for her slot:
     *  it is told where the area is now (as the game does after a jump), or everything past the old edge stays
     *  unseen. The engine's state for her slot exists only after its first update with the viewer open. */
    private static void place() {
        try {
            IsoChunkMap map = IsoWorld.instance.currentCell.chunkMap[SLOT];
            zombie.iso.LightingJNI.teleport(SLOT, map.getWorldXMin(), map.getWorldYMin());
            relight();
        } catch (IllegalStateException notYet) {
            if (++settleTries < 120) settle = 2;
            else System.out.println("[LLMNPC] her viewer: the lighting engine was never ready for her slot: " + notYet);
        } catch (Throwable exc) {
            System.out.println("[LLMNPC] her viewer: her area could not be placed for the lighting engine: " + exc);
        }
    }

    /** Light and sight of her slot are computed anew for the chunks of her area. */
    private static void relight() {
        IsoCell cell = IsoWorld.instance.currentCell;
        IsoChunkMap map = cell.chunkMap[SLOT];
        for (int cy = 0; cy < IsoChunkMap.chunkGridWidth; cy++) {
            for (int cx = 0; cx < IsoChunkMap.chunkGridWidth; cx++) {
                IsoChunk chunk = map.getChunk(cx, cy);
                if (chunk != null) chunk.checkLightingLater_OnePlayer_AllLevels(SLOT);
            }
        }
        LosUtil.cachecleared[SLOT] = true;
        GameTime.instance.lightSourceUpdate = 100.0f;
    }

    private static boolean swaps() {
        if (swapsDone) return true;
        String[][] wanted = {
            // light and sight for her slot
            {"zombie/iso/LightingJNI", "light", "*"},
            // her slot's camera and brightness, set up with the others at the start of a frame
            {"zombie/core/sprite/SpriteRenderState", "view", "prePopulating"},
            // zombies and animals on her picture keep their models; who she can see fades in and out for her slot
            {"zombie/iso/IsoWorld", "view", "sceneCullZombies", "sceneCullAnimals"},
            {"zombie/characters/IsoGameCharacter", "view", "updateSeenVisibility"},
            // things fade in and out for each slot's picture
            {"zombie/iso/IsoObject", "view", "updateAlpha"},
            // a changed square is drawn anew on her picture too
            {"zombie/iso/IsoGridSquare", "view", "RemoveTileObject", "AddSpecialObject", "AddTileObject", "addFloor"},
            {"zombie/iso/fboRenderChunk/FBORenderCutaways", "view", "squareChanged"},
            {"zombie/iso/fboRenderChunk/FBORenderOcclusion", "view", "removeChunkFromWorld"},
            // each slot's "peeking through a window" is reset at the start of a picture (unset, slot 3's is no room at all)
            {"zombie/iso/fboRenderChunk/FBORenderCell", "view", "renderInternal"},
            {"zombie/iso/objects/IsoDoor", "view", "ToggleDoorActual", "ToggleDoorSilent", "toggleGarageDoor"},
            {"zombie/iso/objects/IsoThumpable", "view", "ToggleDoorActual", "ToggleDoorSilent"},
            // the size of a slot's picture: a quarter for hers, the whole screen for his
            {"zombie/iso/IsoCamera", "arg0", "getScreenWidth", "getScreenHeight"},
            {"zombie/core/Core", "arg4", "DoStartFrameStuffInternal", "DoStartFrameNoZoom"},
            {"zombie/vispoly/VisibilityPolygon2$Drawer", "render", "renderToScreen"},
            {"zombie/core/skinnedmodel/model/WorldItemAtlas$RenderJob", "render", "restoreScreenStencil"},
            // where a fourth player would be noticed
            {"zombie/iso/IsoCamera", "humans", "updateAll"},
            {"zombie/core/textures/MultiTextureFBO2", "humans", "render"},
            {"zombie/Lua/LuaManager$GlobalObject", "lua", "getSpecificPlayer"},
            // her picture is drawn after his, before the interface
            {"zombie/gameStates/IngameState", "pass", "renderInternal"},
        };
        for (String[] one : wanted) {
            String[] methods = java.util.Arrays.copyOfRange(one, 2, one.length);
            String result = NpcWorld.swapMore(one[0], one[1], methods);
            if (!"ok".equals(result)) {
                broken = true;
                why = one[0] + ": " + result;
                System.out.println("[LLMNPC] her viewer cannot be set up: " + why);
                return false;
            }
        }
        swapsDone = true;
        System.out.println("[LLMNPC] her viewer: drawing code prepared (" + NpcWorld.swappedMethods() + ")");
        return true;
    }

    // ---- her picture ----

    /** Called by the Lua window while the interface is drawn: her picture into that rectangle (screen pixels). */
    public static void draw(int x, int y, int w, int h) {
        Texture kept = picture;
        if (!open || hidden || kept == null || passes == 0 || w < 16 || h < 16) return;
        try {
            Shader shader = SceneShaderStore.weatherShader;
            if (shader != null) IndieGL.StartShader(shader, SLOT);
            kept.rendershader2(x, y, w, h, 0, 0, pictureW, pictureH, 1.0f, 1.0f, 1.0f, 1.0f);
            if (shader != null) IndieGL.EndShader();
        } catch (Throwable exc) {
            fail("showing", exc);
        }
    }

    /** On the drawing thread, right after her pass: her quarter of the game's offscreen buffer into our texture.
     *  Leaves the bound buffers and the scissor test as it found them. */
    private static final class Copy extends TextureDraw.GenericDrawer {
        volatile int from, x, y, w, h, texture;
        private int target;
        private int attached;
        private boolean failed;

        @Override
        public void render() {
            if (failed || from <= 0 || texture <= 0) return;
            try {
                int draw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
                int read = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
                boolean scissor = GL11.glIsEnabled(GL11.GL_SCISSOR_TEST);
                if (target == 0) target = GL30.glGenFramebuffers();
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, target);
                if (attached != texture) {
                    GL30.glFramebufferTexture2D(GL30.GL_DRAW_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, texture, 0);
                    attached = texture;
                }
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, from);
                if (scissor) GL11.glDisable(GL11.GL_SCISSOR_TEST);
                GL30.glBlitFramebuffer(x, y, x + w, y + h, 0, 0, w, h, GL11.GL_COLOR_BUFFER_BIT, GL11.GL_NEAREST);
                if (scissor) GL11.glEnable(GL11.GL_SCISSOR_TEST);
                GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, read);
                GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, draw);
            } catch (Throwable exc) {
                failed = true;
                System.out.println("[LLMNPC] her viewer: the picture could not be kept: " + exc);
            }
        }
    }

    /** Called on the main thread once a frame, after his picture and its copy to the screen are queued. */
    public static void pass() {
        if (!open) {
            if (closing > 0 && --closing == 0) {
                NpcBody body = her;
                her = null;
                if (body != null && IsoPlayer.players[SLOT] == body) IsoPlayer.players[SLOT] = null;
            }
            return;
        }
        NpcBody body = her;
        if (body == null || body.isDead() || body.getCurrentSquare() == null || !NpcWorld.joinedNow()
                || IsoPlayer.players[SLOT] != body || IsoPlayer.numPlayers > 1 || rw < 16 || rh < 16) {
            return;
        }
        if (settle > 0 && --settle == 0) place();
        if (hidden) return;
        if (++frame % every != 0) return;
        shown(body);
        Core core = Core.getInstance();
        TextureFBO buffer = core.getOffscreenBuffer();
        if (buffer == null || IsoPlayer.players[0] == null) return;
        IsoPlayer was = IsoPlayer.getInstance();
        IsoGameCharacter camera = IsoCamera.getCameraCharacter();
        inPass = true;
        try {
            IsoPlayer.setInstance(body);
            IsoCamera.setCameraCharacter(body);
            IsoCamera.cameras[SLOT].update();
            core.StartFrame(SLOT, false);
            IsoCamera.frameState.set(SLOT);
            IsoSprite.globalOffsetX = -1.0f;
            RenderSettings.getInstance().applyRenderSettings(SLOT);
            IndieGL.disableAlphaTest();
            IndieGL.disableDepthTest();
            ModelOutlines.instance.startFrameMain(SLOT);
            IsoWorld.instance.render();
            ModelOutlines.instance.endFrameMain(SLOT);
            RenderSettings.getInstance().legacyPostRender(SLOT);
            core.EndFrame(SLOT);
            // Her quarter of the buffer is kept in our own texture: the next frame's picture of his overwrites it.
            int sw = core.getScreenWidth();
            int sh = core.getScreenHeight();
            Texture kept = picture;
            if (kept != null && pictureW == sw / 2 && pictureH == sh / 2) {
                COPY.from = buffer.getBufferId();
                COPY.x = sw / 2;
                COPY.y = sh / 2;
                COPY.w = sw / 2;
                COPY.h = sh / 2;
                COPY.texture = kept.getID();
                SpriteRenderer.instance.drawGeneric(COPY);
            }
            passes++;
        } catch (Throwable exc) {
            fail("drawing", exc);
        } finally {
            inPass = false;
            IsoPlayer.setInstance(was);
            if (camera != null) IsoCamera.setCameraCharacter(camera);
            try {
                IsoCamera.frameState.set(0);
            } catch (Throwable ignored) {
            }
        }
    }
}
