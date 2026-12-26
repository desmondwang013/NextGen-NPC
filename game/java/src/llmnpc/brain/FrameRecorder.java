package llmnpc.brain;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.DoubleSupplier;
import java.util.zip.GZIPOutputStream;

/**
 * Records a session frame by frame for replay (2026-11-08): every state the bridge hands over (as a
 * change from the one before), the player's lines, the command lines, every LLM reply, and the save's
 * anchors and long-term memory as they were at the start. scripts/golden_replay.py reads these files
 * as it reads recorded traces, so a session played in the game can be run again through either brain.
 *
 * Gzipped JSON lines in Zomboid/Lua/llmnpc/traces/frames-<date>.jsonl.gz, each {"t": seconds from
 * the start, "kind": ...}. Off unless "Record sessions" is ticked in the options. Holds no API key.
 *
 * Always in place, writing only while on: ticking the option in game starts a new file at once, with a
 * full state first (2026-11-14: ticked after loading, the session was never recorded).
 */
public final class FrameRecorder {
    private Writer out;
    private final DoubleSupplier clock;
    private double started;
    private final File luaDir;
    private Map<String, String> lastState = new LinkedHashMap<>();
    private List<String> lastChat = new ArrayList<>();
    private List<String> lastCommands = new ArrayList<>();
    private boolean filesWritten = false;
    private double flushedAt;
    public File path;

    public FrameRecorder(File luaDir, DoubleSupplier clock) {
        this.luaDir = luaDir;
        this.clock = clock;
    }

    public synchronized boolean isOn() {
        return out != null;
    }

    /** On: a new file from now, starting with a full state. Off: the file is closed. */
    public synchronized void setOn(boolean on) {
        if (on == (out != null)) return;
        if (!on) {
            close();
            Log.info("trace", "recording stopped: " + path);
            return;
        }
        try {
            File folder = new File(luaDir, "llmnpc/traces");
            folder.mkdirs();
            path = new File(folder, "frames-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl.gz");
            out = new OutputStreamWriter(new GZIPOutputStream(new FileOutputStream(path), 1 << 16, true), StandardCharsets.UTF_8);
        } catch (java.io.IOException exc) {
            Log.warn("trace", "could not start the frame trace: " + exc);
            out = null;
            return;
        }
        started = clock.getAsDouble();
        flushedAt = started;
        lastState = new LinkedHashMap<>();
        lastChat = new ArrayList<>();
        lastCommands = new ArrayList<>();
        filesWritten = false;
        write(Py.dict("kind", "start", "format", 1L, "wall", System.currentTimeMillis() / 1000.0));
        Log.info("trace", "recording frames to " + path);
    }

    private synchronized void write(Map<String, Object> record) {
        if (out == null) return;
        Map<String, Object> line = new LinkedHashMap<>();
        line.put("t", Py.round(clock.getAsDouble() - started, 4));
        line.putAll(record);
        try {
            out.write(Py.dumpsUnicode(line));
            out.write("\n");
            double now = clock.getAsDouble();
            if (now - flushedAt >= 2.0) {   // a crash loses at most two seconds
                out.flush();
                flushedAt = now;
            }
        } catch (Exception exc) {
            Log.warn("trace", "could not write the frame trace: " + exc);
        }
    }

    public synchronized void state(String text) {
        if (text == null || out == null) return;
        Map<String, String> state = NativeBody.parseState(text);
        if (!filesWritten && state.containsKey("save")) {
            filesWritten = true;
            String name = state.get("save").replaceAll("[^A-Za-z0-9_.-]", "_");
            write(Py.dict("kind", "files", "save", state.get("save"),
                "anchors", readJson(new File(luaDir, "llmnpc/anchors/" + name + ".json")),
                "memory", readJson(new File(luaDir, "llmnpc/memory/" + name + ".json"))));
        }
        Map<String, Object> changed = new LinkedHashMap<>();
        for (Map.Entry<String, String> e : state.entrySet()) {
            if (!e.getValue().equals(lastState.get(e.getKey()))) changed.put(e.getKey(), e.getValue());
        }
        List<Object> gone = new ArrayList<>();
        for (String k : lastState.keySet()) if (!state.containsKey(k)) gone.add(k);
        if (changed.isEmpty() && gone.isEmpty()) return;
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("kind", "state");
        record.put("set", changed);
        if (!gone.isEmpty()) record.put("del", gone);
        write(record);
        lastState = state;
    }

    public synchronized void chat(List<String> lines) {
        if (out == null || lines == null || lines.equals(lastChat)) return;
        lastChat = new ArrayList<>(lines);
        write(Py.dict("kind", "chat", "lines", new ArrayList<Object>(lines)));
    }

    public synchronized void commands(List<String> lines) {
        if (out == null || lines.equals(lastCommands)) return;
        List<Object> fresh = new ArrayList<>();
        for (String l : lines) if (!lastCommands.contains(l)) fresh.add(l);
        lastCommands = new ArrayList<>(lines);
        write(Py.dict("kind", "cmd", "lines", fresh));
    }

    public void reply(String text, String error, boolean plain) {
        if (out == null) return;
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("kind", plain ? "compaction_reply" : "reply");
        record.put("text", text);
        if (error != null) record.put("error", error);
        write(record);
    }

    public synchronized void close() {
        if (out == null) return;
        try {
            out.close();
        } catch (Exception ignored) {
            // already closed
        }
        out = null;
    }

    private static Object readJson(File file) {
        try {
            return file.isFile() ? Py.loads(Files.readString(file.toPath(), StandardCharsets.UTF_8)) : null;
        } catch (Exception exc) {
            return null;
        }
    }

    /** The transport, with everything through it recorded. */
    public NativeBody.Transport wrap(NativeBody.Transport inner) {
        return new NativeBody.Transport() {
            @Override
            public String readState() {
                String text = inner.readState();
                state(text);
                return text;
            }

            @Override
            public List<String> readChat() {
                List<String> lines = inner.readChat();
                chat(lines);
                return lines;
            }

            @Override
            public void writeCommands(List<String> lines) {
                commands(lines);
                inner.writeCommands(lines);
            }

            @Override
            public void clear() {
                inner.clear();
            }
        };
    }

    /** The LLM client, with every reply recorded in the order it came back. */
    public Llm.Client wrap(Llm.Client inner) {
        return new Llm.Client() {
            @Override
            public Llm.Reply complete(String system, String user, Double timeoutS, boolean plain, Consumer<String> onText) throws Llm.LLMError {
                try {
                    Llm.Reply reply = inner.complete(system, user, timeoutS, plain, onText);
                    reply(reply.text(), null, plain);
                    return reply;
                } catch (Llm.LLMError exc) {
                    reply(null, exc.getMessage(), plain);
                    throw exc;
                }
            }

            @Override
            public String model() {
                return inner.model();
            }
        };
    }
}
