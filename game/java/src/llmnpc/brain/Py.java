package llmnpc.brain;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Python behaviour the brain's text depends on, so the Java brain writes the same prompts as the
 * Python one did (the reference): float formatting (exact binary value, ties to even), repr(),
 * str() of floats, json.loads / json.dumps with key order kept, and a few string methods.
 * Values from JSON: Map (LinkedHashMap), List, Long, Double, String, Boolean, null.
 */
public final class Py {
    private Py() {}

    // ------------------------------------------------------------------ numbers

    /** format(x, ".nf"): correctly rounded from the exact binary value, ties to even, as Python. */
    public static String f(double x, int decimals) {
        if (Double.isNaN(x)) return "nan";
        if (Double.isInfinite(x)) return x > 0 ? "inf" : "-inf";
        BigDecimal value = new BigDecimal(x).setScale(decimals, RoundingMode.HALF_EVEN);
        String text = value.toPlainString();
        if (value.signum() == 0 && (x < 0 || (x == 0 && 1 / x < 0))) {
            text = "-" + text.replace("-", "");   // Python keeps the sign of a negative zero result
        }
        return text;
    }

    /** f"{x:.0f}" */
    public static String f0(double x) {
        return f(x, 0);
    }

    /** round(x, n) as Python 3: to the nearest, ties to even on the exact binary value. */
    public static double round(double x, int decimals) {
        if (Double.isNaN(x) || Double.isInfinite(x)) return x;
        return new BigDecimal(x).setScale(decimals, RoundingMode.HALF_EVEN).doubleValue();
    }

    /** round(x) -> int */
    public static long round(double x) {
        return new BigDecimal(x).setScale(0, RoundingMode.HALF_EVEN).longValue();
    }

    /** f"{x:g}": 6 significant digits, trailing zeros dropped, exponent outside 1e-4 .. 1e6. */
    public static String g(double x) {
        return g(x, 6);
    }

    public static String g(double x, int precision) {
        if (Double.isNaN(x)) return "nan";
        if (Double.isInfinite(x)) return x > 0 ? "inf" : "-inf";
        if (x == 0) return (1 / x < 0) ? "-0" : "0";
        BigDecimal value = new BigDecimal(x).round(new java.math.MathContext(precision, RoundingMode.HALF_EVEN));
        int exponent = value.precision() - value.scale() - 1;
        if (exponent < -4 || exponent >= precision) {
            BigDecimal mantissa = value.movePointLeft(exponent);
            String m = stripZeros(mantissa.toPlainString());
            return m + "e" + (exponent < 0 ? "-" : "+") + (Math.abs(exponent) < 10 ? "0" : "") + Math.abs(exponent);
        }
        return stripZeros(value.toPlainString());
    }

    private static String stripZeros(String text) {
        if (text.indexOf('.') < 0) return text;
        text = text.replaceAll("0+$", "");
        return text.endsWith(".") ? text.substring(0, text.length() - 1) : text;
    }

    /** str(float) / repr(float): the shortest text that reads back the same, Python's layout. */
    public static String str(double x) {
        if (Double.isNaN(x)) return "nan";
        if (Double.isInfinite(x)) return x > 0 ? "inf" : "-inf";
        if (x == 0) return (1 / x < 0) ? "-0.0" : "0.0";
        String shortest = Double.toString(x);   // shortest round-trip digits (JDK 19+)
        BigDecimal value = new BigDecimal(shortest);
        double abs = Math.abs(x);
        if (abs >= 1e16 || abs < 1e-4) {
            BigDecimal unscaled = value.stripTrailingZeros();
            int exponent = unscaled.precision() - unscaled.scale() - 1;
            String digits = unscaled.unscaledValue().abs().toString();
            String mantissa = digits.length() == 1 ? digits : digits.charAt(0) + "." + digits.substring(1);
            return (x < 0 ? "-" : "") + mantissa + "e" + (exponent < 0 ? "-" : "+")
                + (Math.abs(exponent) < 10 ? "0" : "") + Math.abs(exponent);
        }
        String plain = value.stripTrailingZeros().toPlainString();
        return plain.indexOf('.') < 0 ? plain + ".0" : plain;
    }

    /** str() of any number as Python would print it (ints without a point). */
    public static String num(Object n) {
        if (n instanceof Double d) return str(d);
        if (n instanceof Float fl) return str(fl.doubleValue());
        return String.valueOf(n);
    }

    public static boolean isNumber(Object o) {
        return o instanceof Long || o instanceof Integer || o instanceof Double || o instanceof Float
            || o instanceof Boolean;   // bool is an int in Python
    }

    public static boolean isInt(Object o) {
        return o instanceof Long || o instanceof Integer || o instanceof Boolean;
    }

    public static double toDouble(Object o) {
        if (o instanceof Boolean b) return b ? 1 : 0;
        return ((Number) o).doubleValue();
    }

    // ------------------------------------------------------------------ repr

    public static String repr(Object o) {
        if (o == null) return "None";
        if (o instanceof Boolean b) return b ? "True" : "False";
        if (o instanceof String s) return reprString(s);
        if (o instanceof Double || o instanceof Float) return str(((Number) o).doubleValue());
        if (o instanceof Number) return o.toString();
        if (o instanceof Map<?, ?> map) {
            StringBuilder out = new StringBuilder("{");
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) out.append(", ");
                first = false;
                out.append(repr(e.getKey())).append(": ").append(repr(e.getValue()));
            }
            return out.append('}').toString();
        }
        if (o instanceof Collection<?> list) {
            StringBuilder out = new StringBuilder("[");
            boolean first = true;
            for (Object item : list) {
                if (!first) out.append(", ");
                first = false;
                out.append(repr(item));
            }
            return out.append(']').toString();
        }
        return String.valueOf(o);
    }

    public static String reprString(String s) {
        char quote = s.indexOf('\'') >= 0 && s.indexOf('"') < 0 ? '"' : '\'';
        StringBuilder out = new StringBuilder().append(quote);
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == quote || c == '\\') out.append('\\').append(c);
            else if (c == '\n') out.append("\\n");
            else if (c == '\r') out.append("\\r");
            else if (c == '\t') out.append("\\t");
            else if (c < 0x20 || c == 0x7f) out.append(String.format("\\x%02x", (int) c));
            else out.append(c);
        }
        return out.append(quote).toString();
    }

    // ------------------------------------------------------------------ strings

    private static boolean pyspace(int c) {
        return Character.isWhitespace(c) || c == 0x1c || c == 0x1d || c == 0x1e || c == 0x1f || c == 0x85
            || c == 0xa0 || c == 0x2007 || c == 0x202f;
    }

    /** str.strip() */
    public static String strip(String s) {
        int a = 0, b = s.length();
        while (a < b && pyspace(s.charAt(a))) a++;
        while (b > a && pyspace(s.charAt(b - 1))) b--;
        return s.substring(a, b);
    }

    /** str.strip(chars) */
    public static String strip(String s, String chars) {
        int a = 0, b = s.length();
        while (a < b && chars.indexOf(s.charAt(a)) >= 0) a++;
        while (b > a && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(a, b);
    }

    public static String rstrip(String s, String chars) {
        int b = s.length();
        while (b > 0 && chars.indexOf(s.charAt(b - 1)) >= 0) b--;
        return s.substring(0, b);
    }

    public static String lstrip(String s, String chars) {
        int a = 0;
        while (a < s.length() && chars.indexOf(s.charAt(a)) >= 0) a++;
        return s.substring(a);
    }

    /** s[:n] counting code points as Python does. */
    /**
     * A spoken line cut to n code points at the end of its last whole sentence (or else its last whole word),
     * so a long line never stops mid-thought ("... no matter how hard the game got. We").
     */
    public static String cutSpoken(String s, int n) {
        String c = cut(s, n);
        if (c.length() == s.length()) return s;
        int end = -1;
        for (int i = c.length() - 1; i > 0; i--) {
            char ch = c.charAt(i);
            if ((ch == '.' || ch == '!' || ch == '?' || ch == '\u2026') && (i + 1 >= c.length() || c.charAt(i + 1) == ' ')) {
                end = i + 1;
                break;
            }
        }
        if (end >= c.length() / 3) return c.substring(0, end).strip();
        int space = c.lastIndexOf(' ');
        return (space > 0 ? c.substring(0, space) : c).strip() + "\u2026";
    }

    public static String cut(String s, int n) {
        if (s.length() <= n) return s;
        int cps = s.codePointCount(0, s.length());
        if (cps <= n) return s;
        return s.substring(0, s.offsetByCodePoints(0, n));
    }

    /** str.split() with no argument: runs of whitespace, no empty parts. */
    public static List<String> split(String s) {
        List<String> out = new ArrayList<>();
        int i = 0, n = s.length();
        while (i < n) {
            while (i < n && pyspace(s.charAt(i))) i++;
            int start = i;
            while (i < n && !pyspace(s.charAt(i))) i++;
            if (i > start) out.add(s.substring(start, i));
        }
        return out;
    }

    /** str.split(sep): empty parts kept. */
    public static List<String> split(String s, String sep) {
        List<String> out = new ArrayList<>();
        int start = 0, at;
        while ((at = s.indexOf(sep, start)) >= 0) {
            out.add(s.substring(start, at));
            start = at + sep.length();
        }
        out.add(s.substring(start));
        return out;
    }

    /** str.split(sep, maxsplit) */
    public static List<String> split(String s, String sep, int max) {
        List<String> out = new ArrayList<>();
        int start = 0, at;
        while (out.size() < max && (at = s.indexOf(sep, start)) >= 0) {
            out.add(s.substring(start, at));
            start = at + sep.length();
        }
        out.add(s.substring(start));
        return out;
    }

    /** str.rpartition(sep) as {head, sep, tail}. */
    public static String[] rpartition(String s, String sep) {
        int at = s.lastIndexOf(sep);
        if (at < 0) return new String[]{"", "", s};
        return new String[]{s.substring(0, at), sep, s.substring(at + sep.length())};
    }

    /** str.partition(sep) */
    public static String[] partition(String s, String sep) {
        int at = s.indexOf(sep);
        if (at < 0) return new String[]{s, "", ""};
        return new String[]{s.substring(0, at), sep, s.substring(at + sep.length())};
    }

    /** str.capitalize(): first letter upper, the rest lower. */
    public static String capitalize(String s) {
        if (s.isEmpty()) return s;
        return s.substring(0, 1).toUpperCase() + s.substring(1).toLowerCase();
    }

    /** str.title() */
    public static String title(String s) {
        StringBuilder out = new StringBuilder(s.length());
        boolean prevCased = false;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isLetter(c)) {
                out.append(prevCased ? Character.toLowerCase(c) : Character.toUpperCase(c));
                prevCased = true;
            } else {
                out.append(c);
                prevCased = false;
            }
        }
        return out.toString();
    }

    public static String join(String sep, Collection<?> parts) {
        StringBuilder out = new StringBuilder();
        boolean first = true;
        for (Object p : parts) {
            if (!first) out.append(sep);
            first = false;
            out.append(p);
        }
        return out.toString();
    }

    public static boolean truthy(Object o) {
        if (o == null) return false;
        if (o instanceof Boolean b) return b;
        if (o instanceof String s) return !s.isEmpty();
        if (o instanceof Number n) return n.doubleValue() != 0;
        if (o instanceof Collection<?> c) return !c.isEmpty();
        if (o instanceof Map<?, ?> m) return !m.isEmpty();
        return true;
    }

    // ------------------------------------------------------------------ JSON

    /** json.loads */
    public static Object loads(String text) {
        Json parser = new Json(text, 0);
        parser.ws();
        Object value = parser.value();
        parser.ws();
        if (parser.i != text.length()) throw new IllegalArgumentException("Extra data at " + parser.i);
        return value;
    }

    /** json.JSONDecoder().raw_decode(text, start): the first value from start; {value, end}. */
    public static Object[] rawDecode(String text, int start) {
        Json parser = new Json(text, start);
        Object value = parser.value();
        return new Object[]{value, parser.i};
    }

    /** json.dumps(obj) with the defaults: ", " and ": ", ASCII only. */
    public static String dumps(Object o) {
        StringBuilder out = new StringBuilder();
        dump(o, out, true, ", ", ": ");
        return out.toString();
    }

    /** json.dumps(obj, ensure_ascii=False) */
    public static String dumpsUnicode(Object o) {
        StringBuilder out = new StringBuilder();
        dump(o, out, false, ", ", ": ");
        return out.toString();
    }

    /** json.dumps(obj, separators=(",", ":")) */
    public static String dumpsCompact(Object o, boolean ascii) {
        StringBuilder out = new StringBuilder();
        dump(o, out, ascii, ",", ":");
        return out.toString();
    }

    private static void dump(Object o, StringBuilder out, boolean ascii, String item, String key) {
        if (o == null) out.append("null");
        else if (o instanceof Boolean b) out.append(b ? "true" : "false");
        else if (o instanceof String s) dumpString(s, out, ascii);
        else if (o instanceof Double || o instanceof Float) {
            double d = ((Number) o).doubleValue();
            out.append(Double.isNaN(d) ? "NaN" : Double.isInfinite(d) ? (d > 0 ? "Infinity" : "-Infinity") : str(d));
        } else if (o instanceof Number) out.append(o);
        else if (o instanceof Map<?, ?> map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<?, ?> e : map.entrySet()) {
                if (!first) out.append(item);
                first = false;
                Object k = e.getKey();
                dumpString(k instanceof String ks ? ks : k instanceof Double kd ? str(kd) : String.valueOf(k), out, ascii);
                out.append(key);
                dump(e.getValue(), out, ascii, item, key);
            }
            out.append('}');
        } else if (o instanceof Collection<?> list) {
            out.append('[');
            boolean first = true;
            for (Object v : list) {
                if (!first) out.append(item);
                first = false;
                dump(v, out, ascii, item, key);
            }
            out.append(']');
        } else if (o instanceof Object[] arr) {
            dump(List.of(arr), out, ascii, item, key);
        } else {
            dumpString(String.valueOf(o), out, ascii);
        }
    }

    private static void dumpString(String s, StringBuilder out, boolean ascii) {
        out.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '"' -> out.append("\\\"");
                case '\\' -> out.append("\\\\");
                case '\n' -> out.append("\\n");
                case '\r' -> out.append("\\r");
                case '\t' -> out.append("\\t");
                case '\b' -> out.append("\\b");
                case '\f' -> out.append("\\f");
                default -> {
                    if (c < 0x20 || (ascii && c > 0x7e)) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);
                }
            }
        }
        out.append('"');
    }

    /** A strict JSON reader that keeps key order and Python's int / float split. */
    private static final class Json {
        final String s;
        int i;

        Json(String s, int start) {
            this.s = s;
            this.i = start;
        }

        void ws() {
            while (i < s.length() && (s.charAt(i) == ' ' || s.charAt(i) == '\t' || s.charAt(i) == '\n' || s.charAt(i) == '\r')) i++;
        }

        IllegalArgumentException err(String what) {
            return new IllegalArgumentException(what + " at char " + i);
        }

        Object value() {
            ws();
            if (i >= s.length()) throw err("Expecting value");
            char c = s.charAt(i);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': return word("true", Boolean.TRUE);
                case 'f': return word("false", Boolean.FALSE);
                case 'n': return word("null", null);
                case 'N': return word("NaN", Double.NaN);
                case 'I': return word("Infinity", Double.POSITIVE_INFINITY);
                default:
                    if (c == '-' || (c >= '0' && c <= '9')) return number();
                    throw err("Expecting value");
            }
        }

        Object word(String w, Object v) {
            if (!s.startsWith(w, i)) throw err("Expecting value");
            i += w.length();
            return v;
        }

        Object number() {
            int start = i;
            if (s.startsWith("-Infinity", i)) {
                i += 9;
                return Double.NEGATIVE_INFINITY;
            }
            if (s.charAt(i) == '-') i++;
            if (i >= s.length()) throw err("Expecting value");
            if (s.charAt(i) == '0') i++;
            else if (Character.isDigit(s.charAt(i))) while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            else throw err("Expecting value");
            boolean real = false;
            if (i < s.length() && s.charAt(i) == '.' && i + 1 < s.length() && Character.isDigit(s.charAt(i + 1))) {
                real = true;
                i++;
                while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
            }
            if (i < s.length() && (s.charAt(i) == 'e' || s.charAt(i) == 'E')) {
                int save = i;
                i++;
                if (i < s.length() && (s.charAt(i) == '+' || s.charAt(i) == '-')) i++;
                if (i < s.length() && Character.isDigit(s.charAt(i))) {
                    real = true;
                    while (i < s.length() && Character.isDigit(s.charAt(i))) i++;
                } else {
                    i = save;
                }
            }
            String text = s.substring(start, i);
            if (real) return Double.parseDouble(text);
            try {
                return Long.parseLong(text);
            } catch (NumberFormatException e) {
                return new java.math.BigInteger(text).doubleValue();
            }
        }

        String string() {
            i++;   // opening quote
            StringBuilder out = new StringBuilder();
            while (true) {
                if (i >= s.length()) throw err("Unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c == '\\') {
                    if (i >= s.length()) throw err("Unterminated string");
                    char e = s.charAt(i++);
                    switch (e) {
                        case '"' -> out.append('"');
                        case '\\' -> out.append('\\');
                        case '/' -> out.append('/');
                        case 'b' -> out.append('\b');
                        case 'f' -> out.append('\f');
                        case 'n' -> out.append('\n');
                        case 'r' -> out.append('\r');
                        case 't' -> out.append('\t');
                        case 'u' -> {
                            if (i + 4 > s.length()) throw err("Invalid \\uXXXX escape");
                            out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                            i += 4;
                        }
                        default -> throw err("Invalid \\escape");
                    }
                } else if (c < 0x20) {
                    throw err("Invalid control character");
                } else {
                    out.append(c);
                }
            }
        }

        Map<String, Object> object() {
            i++;
            Map<String, Object> out = new LinkedHashMap<>();
            ws();
            if (i < s.length() && s.charAt(i) == '}') {
                i++;
                return out;
            }
            while (true) {
                ws();
                if (i >= s.length() || s.charAt(i) != '"') throw err("Expecting property name enclosed in double quotes");
                String key = string();
                ws();
                if (i >= s.length() || s.charAt(i) != ':') throw err("Expecting ':' delimiter");
                i++;
                out.put(key, value());
                ws();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                if (i < s.length() && s.charAt(i) == '}') {
                    i++;
                    return out;
                }
                throw err("Expecting ',' delimiter");
            }
        }

        List<Object> array() {
            i++;
            List<Object> out = new ArrayList<>();
            ws();
            if (i < s.length() && s.charAt(i) == ']') {
                i++;
                return out;
            }
            while (true) {
                out.add(value());
                ws();
                if (i < s.length() && s.charAt(i) == ',') {
                    i++;
                    continue;
                }
                if (i < s.length() && s.charAt(i) == ']') {
                    i++;
                    return out;
                }
                throw err("Expecting ',' delimiter");
            }
        }
    }

    /** str.format(**values) for {name} fields and {{ }} escapes (no format specs). */
    public static String format(String template, Map<String, String> values) {
        StringBuilder out = new StringBuilder(template.length() + 256);
        int i = 0, n = template.length();
        while (i < n) {
            char c = template.charAt(i);
            if (c == '{') {
                if (i + 1 < n && template.charAt(i + 1) == '{') {
                    out.append('{');
                    i += 2;
                    continue;
                }
                int end = template.indexOf('}', i);
                String name = template.substring(i + 1, end);
                String value = values.get(name);
                if (value == null) throw new IllegalArgumentException("KeyError: " + name);
                out.append(value);
                i = end + 1;
            } else if (c == '}') {
                if (i + 1 < n && template.charAt(i + 1) == '}') i++;
                out.append('}');
                i++;
            } else {
                out.append(c);
                i++;
            }
        }
        return out.toString();
    }

    /** str.format() with no arguments: only the {{ }} escapes. */
    public static String format(String template) {
        return format(template, Map.of());
    }

    // ------------------------------------------------------------------ small helpers

    @SuppressWarnings("unchecked")
    public static Map<String, Object> map(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : null;
    }

    @SuppressWarnings("unchecked")
    public static List<Object> list(Object o) {
        return o instanceof List ? (List<Object>) o : null;
    }

    public static Map<String, Object> dict(Object... kv) {
        Map<String, Object> out = new LinkedHashMap<>();
        for (int i = 0; i + 1 < kv.length; i += 2) out.put((String) kv[i], kv[i + 1]);
        return out;
    }

    public static double hypot(double a, double b) {
        return Math.hypot(a, b);
    }
}
