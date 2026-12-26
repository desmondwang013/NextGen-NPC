package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Anchors (brain/anchors.py): the places and things the player and Amy share by name. Once
 * defined it is a fixed record that code resolves exactly every time; saved per game.
 */
public final class Anchors {
    public static final List<String> KINDS = List.of("area", "point", "object");
    public static final Set<String> POINTING_WORDS = Set.of("here", "there", "this", "that", "it", "this place",
        "that place", "this spot", "that spot", "over here", "over there", "this one", "that one", "the spot", "the place");
    public static final int DEFAULT_RADIUS = 6, MAX_RADIUS = 20, MAX_ANCHORS = 24, MAX_NAME_CHARS = 30;
    public static final Set<String> FILLER = Set.of("our", "the", "my", "your", "a", "this", "that", "place", "spot");
    public static final String POINTED = "THERE";
    private static final Pattern ALNUM = Pattern.compile("[a-z0-9]+");

    /** One more piece of an area (2026-12-10: home is a property, not a box): its yard found by the fences
     * round it, a pen or field he drew, an animal zone he marked. End-exclusive; on one floor. */
    public static final class Part {
        public double x1, y1, x2, y2;
        public long z;
        public String from;

        public Part(double x1, double y1, double x2, double y2, long z, String from) {
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.z = z;
            this.from = from;
        }

        boolean contains(double x, double y, Double z) {
            return x1 <= x && x < x2 && y1 <= y && y < y2 && (z == null || (long) Math.floor(z) == this.z);
        }

        Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("x1", Anchor.num(x1));
            out.put("y1", Anchor.num(y1));
            out.put("x2", Anchor.num(x2));
            out.put("y2", Anchor.num(y2));
            out.put("z", z);
            out.put("from", from);
            return out;
        }
    }

    /** "x1:y1:x2:y2:z;..." from the body (end-exclusive boxes), as parts of this kind. */
    public static List<Part> parseParts(String raw, String from) {
        List<Part> out = new ArrayList<>();
        if (raw == null) return out;
        for (String box : raw.split(";")) {
            String[] n = box.split(":");
            if (n.length < 4) continue;
            try {
                out.add(new Part(Double.parseDouble(n[0]), Double.parseDouble(n[1]), Double.parseDouble(n[2]),
                    Double.parseDouble(n[3]), n.length > 4 ? (long) Double.parseDouble(n[4]) : 0, from));
            } catch (NumberFormatException ignored) {
            }
        }
        return out;
    }

    public static final class Anchor implements Conditions.Area {
        public String id, name, kind;
        public double x1, y1, x2, y2;   // end-exclusive, like the engine's rooms
        public long z = 0;
        public List<String> aliases = new ArrayList<>();
        public String key = "";
        public String shape = "radius";
        public String notes = "";
        public String createdBy = "player";
        public List<Part> parts = new ArrayList<>();

        public Anchor(String id, String name, String kind, double x1, double y1, double x2, double y2, long z,
                      List<String> aliases) {
            this.id = id;
            this.name = name;
            this.kind = kind;
            this.x1 = x1;
            this.y1 = y1;
            this.x2 = x2;
            this.y2 = y2;
            this.z = z;
            if (aliases != null) this.aliases = aliases;
        }

        @Override
        public double[] center() {
            return new double[]{(x1 + x2) / 2, (y1 + y2) / 2};
        }

        @Override
        public boolean contains(double x, double y, Double z) {
            for (Part p : parts) if (p.contains(x, y, z)) return true;
            if (z != null && kind.equals("area") && !shape.equals("building") && (long) (double) z != this.z) return false;
            return x1 <= x && x < x2 && y1 <= y && y < y2;
        }

        public String size() {
            return Py.f0(x2 - x1) + "x" + Py.f0(y2 - y1);
        }

        public String promptText() {
            String what = switch (shape) {
                case "room" -> "room";
                case "building" -> "building";
                case "radius" -> "area " + size();
                case "spot" -> "spot";
                default -> "thing";
            };
            List<String> names = new ArrayList<>();
            names.add(name);
            names.addAll(aliases);
            String text = id + " (" + String.join(", ", names) + "; " + what;
            if (!notes.isEmpty()) text += "; " + notes;
            return text + ")";
        }

        Map<String, Object> toJson() {
            Map<String, Object> out = new LinkedHashMap<>();
            out.put("id", id);
            out.put("name", name);
            out.put("kind", kind);
            out.put("x1", num(x1));
            out.put("y1", num(y1));
            out.put("x2", num(x2));
            out.put("y2", num(y2));
            out.put("z", z);
            out.put("aliases", aliases);
            out.put("key", key);
            out.put("shape", shape);
            out.put("notes", notes);
            out.put("created_by", createdBy);
            if (!parts.isEmpty()) {
                List<Object> list = new ArrayList<>();
                for (Part p : parts) list.add(p.toJson());
                out.put("parts", list);
            }
            return out;
        }

        static Object num(double v) {
            return v == Math.floor(v) && Math.abs(v) < 1e15 ? (Object) (long) v : (Object) v;
        }

        static Anchor fromJson(Map<String, Object> m) {
            List<String> aliases = new ArrayList<>();
            if (m.get("aliases") instanceof List<?> l) for (Object a : l) aliases.add(String.valueOf(a));
            Anchor a = new Anchor((String) m.get("id"), (String) m.get("name"), (String) m.get("kind"),
                Py.toDouble(m.get("x1")), Py.toDouble(m.get("y1")), Py.toDouble(m.get("x2")), Py.toDouble(m.get("y2")),
                m.get("z") == null ? 0 : (long) Py.toDouble(m.get("z")), aliases);
            if (m.get("key") instanceof String k) a.key = k;
            if (m.get("shape") instanceof String s) a.shape = s;
            if (m.get("notes") instanceof String n) a.notes = n;
            if (m.get("created_by") instanceof String c) a.createdBy = c;
            if (m.get("parts") instanceof List<?> l) {
                for (Object o : l) {
                    if (!(o instanceof Map<?, ?> p)) continue;
                    a.parts.add(new Part(Py.toDouble(p.get("x1")), Py.toDouble(p.get("y1")), Py.toDouble(p.get("x2")),
                        Py.toDouble(p.get("y2")), p.get("z") == null ? 0 : (long) Py.toDouble(p.get("z")),
                        p.get("from") instanceof String f ? f : "drawn"));
                }
            }
            return a;
        }
    }

    public static String anchorId(String name, Set<String> taken) {
        List<String> every = new ArrayList<>();
        Matcher m = ALNUM.matcher(name.toLowerCase());
        while (m.find()) every.add(m.group());
        List<String> words = new ArrayList<>();
        for (String w : every) if (!FILLER.contains(w)) words.add(w);
        boolean allDigits = !words.isEmpty();
        for (String w : words) if (!w.chars().allMatch(Character::isDigit)) allDigits = false;
        if (words.isEmpty() || allDigits) words = every.isEmpty() ? List.of("place") : every;
        String base = String.join("_", words).toUpperCase();
        base = base.substring(0, Math.min(16, base.length()));
        if (Character.isDigit(base.charAt(0))) base = "A_" + base;
        String candidate = base;
        int n = 2;
        while (taken.contains(candidate)) {
            candidate = base + n;
            n++;
        }
        return candidate;
    }

    static List<String> phrases(Anchor anchor) {
        List<String> texts = new ArrayList<>();
        texts.add(anchor.name);
        texts.addAll(anchor.aliases);
        texts.add(anchor.id.replace("_", " "));
        Set<String> out = new LinkedHashSet<>();
        for (String raw : texts) {
            String text = Py.strip(raw.toLowerCase());
            if (POINTING_WORDS.contains(text)) continue;
            out.add(text);
            List<String> kept = new ArrayList<>();
            for (String w : Py.split(text)) if (!FILLER.contains(w)) kept.add(w);
            String stripped = String.join(" ", kept);
            if (!stripped.isEmpty() && !POINTING_WORDS.contains(stripped)) out.add(stripped);
        }
        List<String> sorted = new ArrayList<>(out);
        sorted.sort((a, b) -> Integer.compare(b.length(), a.length()));
        return sorted;
    }

    /** What the body reports about one character's square, for proposing a shape. */
    public record Spot(double x, double y, double z, Object[] room, double[] building) {}

    public static final class Store {
        public File path;
        public final Map<String, Anchor> anchors = new LinkedHashMap<>();
        /** The bare spot the player last pointed at, as a target for now ("go and wait there"): one square, replaced
         *  by the next such pointing, never saved or listed (a place to keep gets a name and an anchor of its own). */
        public Anchor pointed;

        public Store(File path) {
            this.path = path;
            if (path != null && path.exists()) load();
        }

        @SuppressWarnings("unchecked")
        private void load() {
            try {
                Object data = Py.loads(Files.readString(path.toPath(), StandardCharsets.UTF_8));
                anchors.clear();
                Object list = ((Map<String, Object>) data).get("anchors");
                if (list instanceof List<?> l) {
                    for (Object item : l) {
                        Anchor a = Anchor.fromJson((Map<String, Object>) item);
                        anchors.put(a.id, a);
                    }
                }
                Log.info("anchors", "loaded " + anchors.size() + " anchors from " + path);
                writeHome();
            } catch (Exception exc) {
                Log.error("anchors", "could not read anchors " + path + ": " + exc);
            }
        }

        public void save() {
            if (path == null) return;
            try {
                path.getParentFile().mkdirs();
                List<Object> list = new ArrayList<>();
                for (Anchor a : anchors.values()) list.add(a.toJson());
                Map<String, Object> data = new LinkedHashMap<>();
                data.put("v", 1L);
                data.put("anchors", list);
                File temp = new File(path.getPath().replaceAll("\\.json$", "") + ".tmp");
                Files.writeString(temp.toPath(), JsonPretty.dumps(data, 1), StandardCharsets.UTF_8);
                Files.move(temp.toPath(), path.toPath(), StandardCopyOption.REPLACE_EXISTING);
                writeHome();
            } catch (Exception exc) {
                Log.error("anchors", "could not save anchors " + path + ": " + exc);
            }
        }

        /** Switch to another game's anchors (the save changed). */
        public void use(File newPath) {
            if (path != null && path.equals(newPath)) return;
            path = newPath;
            anchors.clear();
            if (path.exists()) load();
            else writeHome();
        }

        /** HOME for the game's side (LLMNPC_Home.lua: her chores, the map, the drawing tool): llmnpc/home.txt, first
         * line the save, then one box a line, "x1 y1 x2 y2 z from" (the house first: "house" counts on every floor). */
        void writeHome() {
            if (path == null || path.getParentFile() == null || path.getParentFile().getParentFile() == null) return;
            StringBuilder out = new StringBuilder(path.getName().replaceAll("\\.json$", "")).append('\n');
            Anchor h = anchors.get("HOME");
            if (h != null) {
                out.append(Py.f0(h.x1)).append(' ').append(Py.f0(h.y1)).append(' ').append(Py.f0(h.x2)).append(' ')
                    .append(Py.f0(h.y2)).append(' ').append(h.z).append(' ').append(h.shape.equals("building") ? "house" : h.shape).append('\n');
                for (Part p : h.parts) {
                    out.append(Py.f0(p.x1)).append(' ').append(Py.f0(p.y1)).append(' ').append(Py.f0(p.x2)).append(' ')
                        .append(Py.f0(p.y2)).append(' ').append(p.z).append(' ').append(p.from).append('\n');
                }
            }
            File llmnpc = path.getParentFile().getParentFile();          // Zomboid/Lua/llmnpc
            try {
                Files.writeString(new File(llmnpc, "home.txt").toPath(), out.toString(), StandardCharsets.UTF_8);
                // Since game 42.23 a mod's Lua reads its files from Zomboid/mod_storage/<mod id>/ (2026-12-14: HOME read
                // as none, so her chores, the map and the drawing tool had no home): there too.
                File zomboid = llmnpc.getParentFile() != null ? llmnpc.getParentFile().getParentFile() : null;
                if (zomboid != null && new File(zomboid, "mod_storage").isDirectory()) {
                    File stored = new File(zomboid, "mod_storage/llmnpc/llmnpc");
                    stored.mkdirs();
                    Files.writeString(new File(stored, "home.txt").toPath(), out.toString(), StandardCharsets.UTF_8);
                }
            } catch (Exception exc) {
                Log.error("anchors", "could not write home.txt: " + exc);
            }
        }

        public Set<String> ids() {
            return new LinkedHashSet<>(anchors.keySet());
        }

        public Anchor get(String id) {
            if (id == null) return null;
            if (POINTED.equals(id) && pointed != null) return pointed;
            return anchors.get(id);
        }

        public Anchor findByName(String name) {
            List<String> kept = new ArrayList<>();
            for (String w : Py.split(name.toLowerCase())) if (!FILLER.contains(w)) kept.add(w);
            String wanted = kept.isEmpty() ? name.toLowerCase() : String.join(" ", kept);
            for (Anchor a : anchors.values()) if (phrases(a).contains(wanted)) return a;
            return null;
        }

        public Anchor put(Anchor anchor) {
            anchors.put(anchor.id, anchor);
            save();
            double[] c = anchor.center();
            Log.info("anchors", "anchor " + anchor.id + ": " + anchor.kind + " " + anchor.size() + " at " + Py.f0(c[0]) + "," + Py.f0(c[1]));
            return anchor;
        }

        public boolean forget(String id) {
            if (anchors.remove(id) == null) return false;
            save();
            return true;
        }

        public List<Anchor> mentioned(String text) {
            List<String> words = new ArrayList<>();
            Matcher m = ALNUM.matcher(text.toLowerCase());
            while (m.find()) words.add(m.group());
            String lowered = " " + String.join(" ", words) + " ";
            List<Anchor> found = new ArrayList<>();
            for (Anchor a : anchors.values()) {
                for (String phrase : phrases(a)) {
                    if (lowered.contains(" " + phrase + " ")) {
                        found.add(a);
                        break;
                    }
                }
            }
            return found;
        }

        public String promptLine(double[] here) {
            if (anchors.isEmpty()) return "Anchors: none defined yet.";
            List<String> parts = new ArrayList<>();
            for (Anchor a : anchors.values()) {
                String text = a.promptText();
                if (here != null) text = text.substring(0, text.length() - 1) + "; " + whereFrom(a, here[0], here[1]) + ")";
                parts.add(text);
            }
            return "Anchors: " + String.join(" · ", parts);
        }

        public int size() {
            return anchors.size();
        }
    }

    static String whereFrom(Anchor anchor, double x, double y) {
        if (anchor.contains(x, y, null)) return "you are in it";
        double[] c = anchor.center();
        double gap = Math.hypot(c[0] - x, c[1] - y);
        double angle = Ranking.pymod(Math.toDegrees(Math.atan2(c[0] - x, -(c[1] - y))), 360);
        return Py.f0(gap) + " tiles " + Narrator.COMPASS_NAMES[(int) Math.floor((angle + 22.5) / 45) % 8] + " of you";
    }

    /** {Anchor or null, why}. Turn "this is our yard" into a record, from where the speaker stands. */
    public static Object[] propose(String name, String kind, String shape, Spot spot, Set<String> taken, Object size,
                                   List<String> aliases, Object[] thing) {
        name = Py.cut(Py.strip(name), MAX_NAME_CHARS);
        if (name.isEmpty()) return new Object[]{null, "the place needs a name"};
        if (!KINDS.contains(kind)) return new Object[]{null, "unknown kind " + Py.repr(kind)};
        List<String> kept = new ArrayList<>();
        if (aliases != null) {
            for (String a : aliases) {
                if (a == null || Py.strip(a).isEmpty() || POINTING_WORDS.contains(Py.strip(a).toLowerCase())) continue;
                kept.add(Py.cut(Py.strip(a), MAX_NAME_CHARS));
            }
        }
        if (kept.size() > 4) kept = new ArrayList<>(kept.subList(0, 4));
        String newId = anchorId(name, taken);
        long z = (long) Math.floor(spot.z());
        if (kind.equals("object")) {
            if (thing == null) return new Object[]{null, "no thing to anchor"};
            double x = Math.floor((Double) thing[1]), y = Math.floor((Double) thing[2]);
            Anchor a = new Anchor(newId, name, "object", x, y, x + 1, y + 1, (long) (double) (Double) thing[3], kept);
            a.key = (String) thing[0];
            a.shape = "thing";
            return new Object[]{a, ""};
        }
        if (kind.equals("point") || "spot".equals(shape)) {
            double x = Math.floor(spot.x()), y = Math.floor(spot.y());
            Anchor a = new Anchor(newId, name, "point", x, y, x + 1, y + 1, z, kept);
            a.shape = "spot";
            return new Object[]{a, ""};
        }
        if ("room".equals(shape) || ("".equals(shape) && spot.room() != null)) {
            if (spot.room() == null) return new Object[]{null, "you are not in a room"};
            Object[] r = spot.room();
            Anchor a = new Anchor(newId, name, "area", Py.toDouble(r[1]), Py.toDouble(r[2]), Py.toDouble(r[3]),
                Py.toDouble(r[4]), (long) Py.toDouble(r[5]), kept);
            a.shape = "room";
            return new Object[]{a, ""};
        }
        if ("building".equals(shape)) {
            if (spot.building() == null) return new Object[]{null, "you are not in a building"};
            double[] b = spot.building();
            Anchor a = new Anchor(newId, name, "area", b[0], b[1], b[2], b[3], z, kept);
            a.shape = "building";
            return new Object[]{a, ""};
        }
        int wanted = Py.truthy(size) ? (int) Py.toDouble(size) : DEFAULT_RADIUS;
        int r = Math.max(2, Math.min(wanted, MAX_RADIUS));
        double x = Math.floor(spot.x()), y = Math.floor(spot.y());
        Anchor a = new Anchor(newId, name, "area", x - r, y - r, x + r + 1, y + r + 1, z, kept);
        a.shape = "radius";
        return new Object[]{a, ""};
    }
}
