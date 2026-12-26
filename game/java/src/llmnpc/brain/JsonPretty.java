package llmnpc.brain;

import java.util.Collection;
import java.util.Map;

/** json.dumps(obj, indent=n) layout, for files the Python brain also reads. */
public final class JsonPretty {
    private JsonPretty() {}

    public static String dumps(Object o, int indent) {
        StringBuilder out = new StringBuilder();
        write(o, out, indent, 0);
        return out.toString();
    }

    private static void write(Object o, StringBuilder out, int indent, int level) {
        if (o instanceof Map<?, ?> map) {
            if (map.isEmpty()) {
                out.append("{}");
                return;
            }
            out.append("{\n");
            int i = 0;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                pad(out, indent * (level + 1));
                out.append(Py.dumps(String.valueOf(e.getKey()))).append(": ");
                write(e.getValue(), out, indent, level + 1);
                if (++i < map.size()) out.append(",");
                out.append("\n");
            }
            pad(out, indent * level);
            out.append("}");
        } else if (o instanceof Collection<?> list) {
            if (list.isEmpty()) {
                out.append("[]");
                return;
            }
            out.append("[\n");
            int i = 0;
            for (Object v : list) {
                pad(out, indent * (level + 1));
                write(v, out, indent, level + 1);
                if (++i < list.size()) out.append(",");
                out.append("\n");
            }
            pad(out, indent * level);
            out.append("]");
        } else {
            out.append(Py.dumps(o));
        }
    }

    private static void pad(StringBuilder out, int n) {
        for (int i = 0; i < n; i++) out.append(' ');
    }
}
