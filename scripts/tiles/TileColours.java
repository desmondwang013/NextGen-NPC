import java.awt.Color;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.FileInputStream;
import java.io.BufferedInputStream;
import java.io.IOException;
import java.io.PrintWriter;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import javax.imageio.ImageIO;

/**
 * Reads the game's tile texture packs (PZPK: pages of named rectangles, each page a PNG) and
 * writes the main colour of every prop and outside-wall tile, "tile_name=colour", one per line.
 * The game stores no colour for tiles; asked "what colour is that building?" she could only guess.
 *
 * Usage: java TileColours out.txt pack1 [pack2 ...]
 * Optional: -sheet tiles.txt dir  writes contact sheets of the listed tiles for labelling by eye.
 */
public final class TileColours {
    record Entry(String name, int x, int y, int w, int h) {}

    /** Tile sets whose colour is worth knowing: props, and the outside of buildings. */
    static boolean wanted(String name) {
        String n = name.toLowerCase();
        // Outer walls come in many sets (exterior, commercial, garage, burnt); interior walls are not
        // what "what colour is that building?" asks about.
        if (n.startsWith("walls_") && !n.startsWith("walls_interior")) return true;
        for (String skip : new String[] {"floors_", "blends_", "walls_", "roofs_", "e_newgrass", "d_", "overlay",
                "street_trafficlines", "blood_", "fixtures_doors_frames", "lighting_", "location_sewer"}) {
            if (n.startsWith(skip)) return false;
        }
        return true;
    }

    /** Same words as the mod's (Surroundings.colourName), plus brown for dark, dull oranges. */
    static String colourName(float hue, float saturation, float value) {
        return colourName(hue, saturation, value, false);
    }

    /** leaves: a tree or bush tile, where vivid orange is autumn, not wood. */
    static String colourName(float hue, float saturation, float value, boolean leaves) {
        if (value < 0.15f) return "black";
        // A white fence or window frame half in shade measures 0.6-0.75, the same as a light grey
        // panel: neither is plain grey (checked by eye, 2026-11-06).
        if (saturation < 0.15f) return value > 0.75f ? "white" : value > 0.6f ? "light grey" : value > 0.38f ? "grey" : "black";
        String[] names = {"red", "orange", "yellow", "green", "teal", "blue", "purple", "pink"};
        float[] edges = {0.04f, 0.11f, 0.19f, 0.45f, 0.53f, 0.71f, 0.81f, 0.95f};
        String name = "red";
        for (int i = 0; i < edges.length; i++) {
            if (hue < edges[i]) { name = names[i]; break; }
        }
        // Game textures are muted: a rusty hydrant is dark red, bricks are dull orange, a news box
        // is dull yellow (checked by eye against the tile images, 2026-11-06).
        // Beige walls and cloth: pale, barely tinted yellow or orange (checked by eye, 2026-11-06).
        if ((name.equals("yellow") || name.equals("orange")) && saturation < 0.3f && value >= 0.65f) return "tan";
        // Autumn leaves are vivid orange at middle brightness (saturation 0.9, value 0.44); dark wood
        // as vivid is darker (0.28) and stays brown.
        if (leaves && name.equals("orange") && saturation >= 0.8f && value >= 0.38f) return "orange";
        if (name.equals("orange") && value < 0.7f) return "brown";
        if (name.equals("red") && saturation < 0.35f) return "brown";
        if (name.equals("yellow") && value < 0.65f && saturation < 0.55f) return "tan";
        if (value < 0.45f) return "dark " + name;
        return name;
    }

    /** "red", "white and red": the main colour, and a second one covering a quarter or more. */
    static String colourOf(BufferedImage page, Entry e) {
        Map<String, Integer> counts = new HashMap<>();
        List<Float> pale = new ArrayList<>();   // brightness of the untinted, not-black pixels
        int total = 0;
        float[] hsv = new float[3];
        boolean leaves = e.name.startsWith("e_") || e.name.startsWith("f_");
        for (int y = e.y; y < e.y + e.h; y++) {
            for (int x = e.x; x < e.x + e.w; x++) {
                int pixel = page.getRGB(x, y);
                if ((pixel >>> 24) < 160) continue;
                Color.RGBtoHSB((pixel >> 16) & 255, (pixel >> 8) & 255, pixel & 255, hsv);
                counts.merge(colourName(hsv[0], hsv[1], hsv[2], leaves), 1, Integer::sum);
                if (hsv[1] < 0.15f && hsv[2] > 0.38f) pale.add(hsv[2]);
                total++;
            }
        }
        if (total < 12) return null;
        // Shades of one colour count together ("dark red" and "red", "light grey" and "grey"): shading,
        // not two colours. A colour is named by its biggest shade, or plainly when two shades are big.
        Map<String, Integer> families = new HashMap<>();
        Map<String, String> shown = new HashMap<>();
        for (Map.Entry<String, Integer> c : counts.entrySet()) {
            String base = c.getKey().replace("dark ", "").replace("light ", "");
            families.merge(base, c.getValue(), Integer::sum);
        }
        for (String base : families.keySet()) {
            List<Map.Entry<String, Integer>> shades = new ArrayList<>();
            for (Map.Entry<String, Integer> c : counts.entrySet()) {
                if (c.getKey().replace("dark ", "").replace("light ", "").equals(base)) shades.add(c);
            }
            shades.sort((a, b) -> b.getValue() - a.getValue());
            boolean mixed = shades.size() > 1 && shades.get(1).getValue() >= 0.25 * total;
            shown.put(base, mixed ? base : shades.get(0).getKey());
        }
        List<Map.Entry<String, Integer>> ranked = new ArrayList<>(families.entrySet());
        ranked.sort((a, b) -> b.getValue() - a.getValue());
        // Outlines and shadow are black: a black main colour only counts if it is most of the tile.
        if (ranked.get(0).getKey().equals("black") && ranked.size() > 1 && ranked.get(0).getValue() < 0.6 * total) {
            ranked.remove(0);
        }
        String main = shown.get(ranked.get(0).getKey());
        if (whiteInShade(main, ranked, pale)) return "white";
        if (ranked.size() > 1 && ranked.get(1).getValue() >= 0.25 * total && !ranked.get(1).getKey().equals("black")) {
            main = main + " and " + shown.get(ranked.get(1).getKey());
        }
        return main;
    }

    /**
     * A white fence or window frame in the game's lighting is half in shade, so most of it measures
     * grey. Grey whose light side is near white, and whose middle is light too, is white paint.
     */
    static boolean whiteInShade(String main, List<Map.Entry<String, Integer>> ranked, List<Float> pale) {
        boolean greyish = main.endsWith("grey") || (main.equals("white") && ranked.size() > 1
                && ranked.get(1).getKey().endsWith("grey") && ranked.get(1).getValue() >= 0.25 * pale.size());
        if (!greyish || pale.size() < 12) return false;
        pale.sort(null);
        float middle = pale.get(pale.size() / 2), light = pale.get((int) (pale.size() * 0.9));
        return middle >= 0.62f && light >= 0.85f;
    }

    static String text(DataInputStream in) throws IOException {
        int length = Integer.reverseBytes(in.readInt());
        byte[] bytes = in.readNBytes(length);
        return new String(bytes, StandardCharsets.ISO_8859_1);
    }

    static int number(DataInputStream in) throws IOException {
        return Integer.reverseBytes(in.readInt());
    }

    /** A PNG in an old pack: signature and chunks up to IEND, then an optional 0xDEADBEEF marker. */
    static byte[] oldPng(DataInputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        out.write(in.readNBytes(8));
        while (true) {
            int length = in.readInt();   // PNG chunk lengths are big-endian
            byte[] type = in.readNBytes(4);
            out.write(ByteBuffer.allocate(4).putInt(length).array());
            out.write(type);
            out.write(in.readNBytes(length + 4));   // data and CRC
            if (new String(type, StandardCharsets.ISO_8859_1).equals("IEND")) break;
        }
        in.mark(4);
        if (Integer.reverseBytes(in.readInt()) != 0xDEADBEEF) in.reset();
        return out.toByteArray();
    }

    interface Visit {
        void page(BufferedImage image, List<Entry> entries) throws IOException;
    }

    static void read(String pack, Visit visit) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(pack), 1 << 20))) {
            in.mark(8);
            byte[] magic = in.readNBytes(4);
            // Older packs (JumboTrees2x) have no "PZPK" header and no length before each PNG.
            boolean old = !new String(magic, StandardCharsets.ISO_8859_1).equals("PZPK");
            if (old) in.reset();
            else number(in);   // version
            int pages = number(in);
            for (int p = 0; p < pages; p++) {
                text(in);
                int count = number(in);
                number(in);   // has alpha
                List<Entry> entries = new ArrayList<>();
                for (int i = 0; i < count; i++) {
                    String name = text(in);
                    int x = number(in), y = number(in), w = number(in), h = number(in);
                    number(in); number(in); number(in); number(in);   // offsets and full size
                    entries.add(new Entry(name, x, y, w, h));
                }
                byte[] png = old ? oldPng(in) : in.readNBytes(number(in));
                BufferedImage image = ImageIO.read(new ByteArrayInputStream(png));
                if (image != null) visit.page(image, entries);
            }
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length >= 3 && args[0].equals("-sheet")) {
            sheets(args);
            return;
        }
        Map<String, String> colours = new TreeMap<>();
        for (int i = 1; i < args.length; i++) {
            read(args[i], (image, entries) -> {
                for (Entry e : entries) {
                    if (!wanted(e.name) || colours.containsKey(e.name)) continue;
                    String colour = colourOf(image, e);
                    if (colour != null) colours.put(e.name, colour);
                }
            });
            System.out.println(args[i] + ": " + colours.size() + " tiles so far");
        }
        try (PrintWriter out = new PrintWriter(args[0], StandardCharsets.UTF_8)) {
            out.println("# Main colour of each prop and outside-wall tile, measured from the game's texture packs");
            out.println("# by scripts/tiles/TileColours.java. Regenerate after a game update.");
            for (Map.Entry<String, String> entry : colours.entrySet()) out.println(entry.getKey() + "=" + entry.getValue());
        }
        System.out.println("wrote " + colours.size() + " tiles to " + args[0]);
    }

    /** -sheet names.txt outdir pack...: each listed tile as its own PNG, for labelling by eye. */
    static void sheets(String[] args) throws IOException {
        java.util.Set<String> wanted = new java.util.HashSet<>(java.nio.file.Files.readAllLines(java.nio.file.Path.of(args[1])));
        java.io.File dir = new java.io.File(args[2]);
        dir.mkdirs();
        for (int i = 3; i < args.length; i++) {
            read(args[i], (image, entries) -> {
                for (Entry e : entries) {
                    if (!wanted.contains(e.name)) continue;
                    ImageIO.write(image.getSubimage(e.x, e.y, e.w, e.h), "png", new java.io.File(dir, e.name + ".png"));
                }
            });
        }
    }
}
