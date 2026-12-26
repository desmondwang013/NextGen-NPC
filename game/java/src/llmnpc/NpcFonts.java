package llmnpc;

import java.io.BufferedReader;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import me.zed_0xff.zombie_buddy.Exposer;
import zombie.ZomboidFileSystem;
import zombie.core.fonts.AngelCodeFont;
import zombie.ui.TextManager;
import zombie.ui.UIFont;

/**
 * Characters the loaded fonts cannot draw (2026-12-22: she answers in the language the player types in, and
 * that has to be readable). The game loads the fonts of its own language only, so Chinese typed into an English
 * game came out as "?", and its Chinese set is cut from a Traditional face, so about 2,100 Simplified characters
 * (还 这 吗 烦) vanished even in a Chinese game. When a line holds a character the fonts lack, the glyphs are
 * borrowed: from the game's own font set for that script (media/fonts/CN, JP, KO, RU, PL, TH), and for the
 * Simplified gap from our own files (media/llmnpc_fonts, made by scripts/make_sc_font.py). Nothing is loaded
 * until such a character turns up, so a player who never leaves the game's language pays nothing.
 */
@Exposer.LuaClass
public final class NpcFonts {
    private NpcFonts() {}

    private static final String[] SIZES = {"Small", "Medium", "Large"};
    private static final int SIZE_FIT = 8;          // a donor this many pixels of line height off is not used
    private static final Pattern LINE_HEIGHT = Pattern.compile("lineHeight=(\\d+)");
    private static final Pattern FONT_BLOCK = Pattern.compile("font\\s+(\\w+)\\s*\\{[^}]*?fnt\\s*=\\s*([^,\\s}]+)");

    private static AngelCodeFont small;             // the Small font the state below belongs to: a font reload makes a new one
    private static final Set<String> asked = new HashSet<>();
    private static final List<Donor> loading = new ArrayList<>();
    private static int groups;

    /** A borrowed font: its line height as its file states it, and the request it was loaded for. */
    private static final class Donor {
        final AngelCodeFont font; final int height; final int group;
        Donor(AngelCodeFont font, int height, int group) { this.font = font; this.height = height; this.group = group; }
    }

    /** Call with any text about to be shown: starts borrowing glyphs for what the fonts cannot draw. */
    public static void cover(String text) {
        if (text == null || text.isEmpty()) return;
        try {
            AngelCodeFont now = TextManager.instance.getFontFromEnum(UIFont.Small);
            if (now == null) return;
            if (now != small) { small = now; asked.clear(); loading.clear(); }
            for (int i = 0; i < text.length(); i++) {
                char c = text.charAt(i);
                if (c < 0x100 || has(small, c)) continue;
                String script = script(c);
                if (script == null || !asked.add(script)) continue;
                if (script.equals("CN")) {
                    if (!has(small, '\u4f60')) borrowGame("CN");       // no Chinese at all: the game's own set first
                    borrowOurs();                                       // then the Simplified characters that set lacks
                } else {
                    borrowGame(script);
                }
            }
            pump();
        } catch (Throwable t) {
            warn("fonts: " + t);
        }
    }

    /**
     * Grafts the requests whose pictures have all arrived. Each font takes from the donor nearest to its own
     * size (the first run gave every font the first donor to finish loading, glyphs of line height 45 in a
     * font of 26). Cheap when nothing is pending; Lua calls it each tick.
     */
    public static void pump() {
        if (loading.isEmpty()) return;
        try {
            Set<Integer> waiting = new HashSet<>(), done = new HashSet<>();
            for (Donor d : loading) if (d.font.isLoading()) waiting.add(d.group);
            for (Donor d : loading) if (!waiting.contains(d.group)) done.add(d.group);
            for (int group : done) {
                int grafted = 0;
                for (AngelCodeFont target : targets()) {
                    Donor best = null;
                    for (Donor d : loading) {
                        if (d.group != group) continue;
                        if (best == null || Math.abs(d.height - target.getLineHeight()) < Math.abs(best.height - target.getLineHeight())) best = d;
                    }
                    if (best != null) grafted += graft(target, best);
                }
                info("fonts: " + grafted + " glyphs borrowed (request " + group + ")");
            }
            loading.removeIf(d -> done.contains(d.group));
        } catch (Throwable t) {
            loading.clear();
            warn("fonts: " + t);
        }
    }

    public static boolean pending() { return !loading.isEmpty(); }

    private static void info(String line) { System.out.println("[LLMNPC] " + line); }
    private static void warn(String line) { System.out.println("[LLMNPC] " + line); }

    private static boolean has(AngelCodeFont font, char c) {
        return c < font.chars.length && font.chars[c] != null;
    }

    /** The game's font folder that draws this character, or null when none of them does. */
    private static String script(char c) {
        if (c >= 0x0400 && c <= 0x052F) return "RU";
        if (c >= 0x0E00 && c <= 0x0E7F) return "TH";
        if (c >= 0x0100 && c <= 0x024F) return "PL";
        if ((c >= 0x1100 && c <= 0x11FF) || (c >= 0x3130 && c <= 0x318F) || (c >= 0xAC00 && c <= 0xD7AF)) return "KO";
        if (c >= 0x3040 && c <= 0x30FF) return "JP";
        if ((c >= 0x2E80 && c <= 0x9FFF) || (c >= 0xFF00 && c <= 0xFFEF)) return "CN";
        return null;
    }

    /** The fonts text is drawn with, each once: the bitmap ones of ordinary text sizes. */
    private static List<AngelCodeFont> targets() {
        IdentityHashMap<AngelCodeFont, Boolean> seen = new IdentityHashMap<>();
        List<AngelCodeFont> out = new ArrayList<>();
        for (AngelCodeFont font : TextManager.instance.enumToFont) {
            if (font == null || font.isSdf() || seen.put(font, true) != null) continue;
            out.add(font);
        }
        return out;
    }

    private static Set<Integer> heights() {
        Set<Integer> out = new HashSet<>();
        for (AngelCodeFont font : targets()) out.add(font.getLineHeight());
        return out;
    }

    /** The game's own Small, Medium and Large of another language, in the sizes nearest to the loaded fonts. */
    private static void borrowGame(String folder) {
        String list = ZomboidFileSystem.instance.getString("media/fonts/" + folder + "/fonts.txt");
        File file = new File(list);
        if (!file.isFile()) return;
        TreeMap<Integer, String> bySize = new TreeMap<>();
        try {
            Matcher m = FONT_BLOCK.matcher(Files.readString(file.toPath(), StandardCharsets.UTF_8));
            while (m.find()) {
                if (!Arrays.asList(SIZES).contains(m.group(1))) continue;
                for (String scale : new String[]{"1x", "2x", "3x", "4x"}) {
                    String path = "media/fonts/" + folder + "/" + scale + "/" + m.group(2);
                    int height = lineHeight(path);
                    if (height > 0) bySize.putIfAbsent(height, path);
                }
            }
        } catch (Exception e) {
            warn("fonts: " + folder + ": " + e);
        }
        load(bySize);
    }

    /** Our Simplified Chinese supplement: one file per line height, named by it. */
    private static void borrowOurs() {
        TreeMap<Integer, String> bySize = new TreeMap<>();
        for (int height : new int[]{19, 26, 29, 33, 38, 40, 45, 50}) {
            String path = "media/llmnpc_fonts/sc" + height + ".fnt";
            if (lineHeight(path) > 0) bySize.put(height, path);
        }
        load(bySize);
    }

    private static void load(TreeMap<Integer, String> bySize) {
        TreeMap<Integer, String> wanted = new TreeMap<>();
        int group = ++groups;
        for (int height : heights()) {
            Integer below = bySize.floorKey(height), above = bySize.ceilingKey(height);
            Integer pick = below == null ? above : above == null ? below : (height - below <= above - height ? below : above);
            if (pick != null && Math.abs(pick - height) <= SIZE_FIT) wanted.put(pick, bySize.get(pick));
        }
        for (var e : wanted.entrySet()) {
            try {
                loading.add(new Donor(new AngelCodeFont(e.getValue(), (String) null), e.getKey(), group));
            } catch (Exception x) {
                warn("fonts: " + e.getValue() + ": " + x);
            }
        }
    }

    private static int lineHeight(String path) {
        File file = new File(ZomboidFileSystem.instance.getString(path));
        if (!file.isFile()) return 0;
        try (BufferedReader in = Files.newBufferedReader(file.toPath(), StandardCharsets.ISO_8859_1)) {
            for (int i = 0; i < 3; i++) {
                String line = in.readLine();
                if (line == null) break;
                Matcher m = LINE_HEIGHT.matcher(line);
                if (m.find()) return Integer.parseInt(m.group(1));
            }
        } catch (Exception e) {
            // unreadable: not a donor
        }
        return 0;
    }

    /** Fills the target's empty places from the donor when their sizes fit; the target's own glyphs stay. */
    private static int graft(AngelCodeFont target, Donor donor) {
        int lift = target.getLineHeight() - donor.height;
        if (Math.abs(lift) > SIZE_FIT) return 0;
        AngelCodeFont.CharDef[] from = donor.font.chars;
        AngelCodeFont.CharDef[] to = target.chars.length >= from.length ? target.chars : Arrays.copyOf(target.chars, from.length);
        int count = 0;
        for (int c = 0x100; c < from.length; c++) {
            if (from[c] == null || to[c] != null) continue;
            to[c] = lift == 0 ? from[c] : lifted(target, from[c], lift / 2);
            count++;
        }
        target.chars = to;
        return count;
    }

    private static AngelCodeFont.CharDef lifted(AngelCodeFont owner, AngelCodeFont.CharDef glyph, int down) {
        AngelCodeFont.CharDef copy = owner.new CharDef();
        copy.id = glyph.id; copy.image = glyph.image; copy.page = glyph.page; copy.dlIndex = glyph.dlIndex;
        copy.x = glyph.x; copy.y = glyph.y; copy.width = glyph.width; copy.height = glyph.height;
        copy.xoffset = glyph.xoffset; copy.xadvance = glyph.xadvance;
        copy.yoffset = (short) (glyph.yoffset + down);
        return copy;
    }
}
