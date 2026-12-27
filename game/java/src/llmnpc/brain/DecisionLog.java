package llmnpc.brain;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashMap;
import java.util.Map;

/** Append-only JSON lines log of every decision (brain/decision_log.py). Holds no API keys. */
public class DecisionLog {
    public final File path;

    public DecisionLog(File folder) {
        if (folder != null) folder.mkdirs();
        if (folder != null) prune(folder);
        path = folder == null ? null
            : new File(folder, "decisions-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl");
    }

    static final int KEPT = 9;   // older sessions kept beside the new one

    /** These logs hold what was said: only the newest sessions stay on the disk. */
    static void prune(File folder) {
        try {
            File[] old = folder.listFiles((d, n) -> n.startsWith("decisions-") && n.endsWith(".jsonl"));
            if (old == null || old.length <= KEPT) return;
            java.util.Arrays.sort(old, java.util.Comparator.comparing(File::getName));
            for (int i = 0; i < old.length - KEPT; i++) old[i].delete();
        } catch (RuntimeException exc) {
            // the log is a convenience: never in the way of starting
        }
    }

    /** kv: alternating names and values, in order. */
    public synchronized void write(String kind, Object... kv) {
        Map<String, Object> record = new LinkedHashMap<>();
        record.put("t", Py.round(System.currentTimeMillis() / 1000.0, 3));
        record.put("kind", kind);
        for (int i = 0; i + 1 < kv.length; i += 2) {
            if (kv[i + 1] instanceof Map<?, ?> m && "**".equals(kv[i])) {
                for (Map.Entry<?, ?> e : m.entrySet()) record.put(String.valueOf(e.getKey()), e.getValue());
            } else {
                record.put((String) kv[i], kv[i + 1]);
            }
        }
        written(kind, record);
        if (path == null) return;
        try (Writer out = new OutputStreamWriter(new FileOutputStream(path, true), StandardCharsets.UTF_8)) {
            out.write(Py.dumpsUnicode(record) + "\n");
        } catch (Exception exc) {
            Log.error("log", "could not write the decision log: " + exc);
        }
    }

    /** For tests and replays: every record as it is written. */
    protected void written(String kind, Map<String, Object> record) {}
}
