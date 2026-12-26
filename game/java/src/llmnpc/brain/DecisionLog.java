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
        path = folder == null ? null
            : new File(folder, "decisions-" + LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd_HH-mm-ss")) + ".jsonl");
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
