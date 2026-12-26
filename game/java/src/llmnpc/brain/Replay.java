package llmnpc.brain;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;

/**
 * Runs the Java brain on frames recorded from a session (scripts/golden_replay.py writes them) and
 * writes every prompt and command, to compare with what the Python brain sent on the same frames.
 * Usage: java -cp llmnpc.jar;projectzomboid.jar llmnpc.brain.Replay input.json output.jsonl
 */
public final class Replay {
    private Replay() {}

    static final String FALLBACK_REPLY = "{\"v\": 1, \"say\": \"\", \"plan\": [{\"module\": \"follow\", \"target\": \"P1\"}]}";

    @SuppressWarnings("unchecked")
    public static void main(String[] args) throws Exception {
        Log.quiet = true;
        Needs.QuickLines.firstChoice = true;
        Map<String, Object> data = (Map<String, Object>) Py.loads(Files.readString(new File(args[0]).toPath(), StandardCharsets.UTF_8));
        List<Object> frames = (List<Object>) data.get("frames");
        List<Object> replies = (List<Object>) data.get("replies");
        File work = Files.createTempDirectory("replay_java").toFile();
        File anchorsDir = new File(work, "Lua/llmnpc/anchors");
        anchorsDir.mkdirs();
        if (data.get("anchors") != null && !frames.isEmpty()) {
            String state = (String) ((Map<String, Object>) frames.get(0)).get("state");
            String save = NativeBody.parseState(state).getOrDefault("save", "save");
            Files.writeString(new File(anchorsDir, save + ".json").toPath(), Py.dumps(data.get("anchors")), StandardCharsets.UTF_8);
        }
        if (data.get("memory") != null && !frames.isEmpty()) {
            String state = (String) ((Map<String, Object>) frames.get(0)).get("state");
            String save = NativeBody.parseState(state).getOrDefault("save", "save");
            File memoryDir = new File(work, "Lua/llmnpc/memory");
            memoryDir.mkdirs();
            Files.writeString(new File(memoryDir, save + ".json").toPath(), Py.dumps(data.get("memory")), StandardCharsets.UTF_8);
        }
        List<Map<String, Object>> out = new ArrayList<>();
        double[] clock = {0.0};
        Object[] frame = {null};
        List<String> written = new ArrayList<>();
        NativeBody.Transport transport = new NativeBody.Transport() {
            @Override
            public String readState() {
                return frame[0] == null ? null : (String) ((Map<String, Object>) frame[0]).get("state");
            }

            @Override
            public List<String> readChat() {
                List<String> lines = new ArrayList<>();
                for (Object o : (List<Object>) ((Map<String, Object>) frame[0]).get("chat")) lines.add((String) o);
                return lines;
            }

            @Override
            public void writeCommands(List<String> lines) {
                written.clear();
                written.addAll(lines);
            }
        };
        NativeBody body = new NativeBody(transport, "Amy", () -> clock[0]);
        int[] n = {0};
        Llm.Client llm = new Llm.Client() {
            @Override
            public Llm.Reply complete(String system, String user, Double timeoutS, boolean plain, Consumer<String> onText) {
                if (plain) {
                    out.add(record("compaction", null, user));
                    return new Llm.Reply("none", null, null, null, null);
                }
                out.add(record("prompt", null, user));
                String text = n[0] < replies.size() ? (String) replies.get(n[0]) : FALLBACK_REPLY;
                n[0]++;
                if (onText != null) onText.accept(text);
                return new Llm.Reply(text, null, null, null, null);
            }

            @Override
            public String model() {
                return "scripted";
            }
        };
        MiniLM meaning = null;
        if (args.length > 2) {
            meaning = new MiniLM();
            meaning.load(new File(args[2]));
        }
        Brain brain = new Brain(body, llm, new DecisionLog(new File(work, "logs")), Narrator.Profile.load("immersion"), "Amy", 25,
            () -> clock[0], Runnable::run, null, anchorsDir, true, meaning, "normal");
        out.add(record("system", null, brain.system));
        long seen = 0;
        for (Object f : frames) {
            frame[0] = f;
            clock[0] = Py.toDouble(((Map<String, Object>) f).get("t"));
            brain.step();
            for (String line : new ArrayList<>(written)) {
                long number = Long.parseLong(Py.split(line, " ", 1).get(0));
                if (number > seen) {
                    seen = number;
                    out.add(record("cmd", clock[0], line));
                }
            }
        }
        StringBuilder text = new StringBuilder();
        for (Map<String, Object> r : out) text.append(Py.dumps(r)).append("\n");
        Files.writeString(new File(args[1]).toPath(), text.toString(), StandardCharsets.UTF_8);
    }

    static Map<String, Object> record(String kind, Double t, String text) {
        Map<String, Object> r = new LinkedHashMap<>();
        r.put("kind", kind);
        if (t != null) r.put("t", t);
        r.put("text", text);
        return r;
    }
}
