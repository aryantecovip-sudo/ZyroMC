package in.zyromc.delivery;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A tiny JSON reader - just enough for the Worker's responses.
 * Kept dependency-free on purpose: the plugin has to load on any host without
 * dragging a shaded Gson into the classpath.
 *
 * Supported: objects, arrays, strings (with \\" \\\\ \\/ \\b \\f \\n \\r \\t \\uXXXX),
 * numbers, true / false / null. No comments, no trailing commas - which is fine,
 * because the Worker emits plain JSON.stringify output.
 */
public final class Json {

    private final String src;
    private int i;

    private Json(String src) { this.src = src; }

    public static Object parse(String text) {
        Json p = new Json(text);
        p.ws();
        Object v = p.value();
        p.ws();
        if (p.i < p.src.length()) throw p.err("trailing content");
        return v;
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> obj(Object o) {
        return o instanceof Map ? (Map<String, Object>) o : new LinkedHashMap<String, Object>();
    }

    @SuppressWarnings("unchecked")
    public static List<Object> arr(Object o) {
        return o instanceof List ? (List<Object>) o : new ArrayList<Object>();
    }

    public static String str(Object o) {
        return o == null ? null : String.valueOf(o);
    }

    public static long num(Object o) {
        if (o instanceof Number) return ((Number) o).longValue();
        try { return Long.parseLong(String.valueOf(o)); } catch (Exception e) { return 0L; }
    }

    private Object value() {
        if (i >= src.length()) throw err("unexpected end");
        char c = src.charAt(i);
        switch (c) {
            case '{': return object();
            case '[': return array();
            case '"': return string();
            case 't': expect("true"); return Boolean.TRUE;
            case 'f': expect("false"); return Boolean.FALSE;
            case 'n': expect("null"); return null;
            default: return number();
        }
    }

    private Map<String, Object> object() {
        Map<String, Object> m = new LinkedHashMap<String, Object>();
        i++; ws();
        if (peek() == '}') { i++; return m; }
        while (true) {
            ws();
            String k = string();
            ws();
            if (peek() != ':') throw err("expected :");
            i++; ws();
            m.put(k, value());
            ws();
            char c = peek();
            if (c == ',') { i++; continue; }
            if (c == '}') { i++; return m; }
            throw err("expected , or }");
        }
    }

    private List<Object> array() {
        List<Object> l = new ArrayList<Object>();
        i++; ws();
        if (peek() == ']') { i++; return l; }
        while (true) {
            ws();
            l.add(value());
            ws();
            char c = peek();
            if (c == ',') { i++; continue; }
            if (c == ']') { i++; return l; }
            throw err("expected , or ]");
        }
    }

    private String string() {
        if (peek() != '"') throw err("expected string");
        i++;
        StringBuilder sb = new StringBuilder();
        while (true) {
            if (i >= src.length()) throw err("unterminated string");
            char c = src.charAt(i++);
            if (c == '"') return sb.toString();
            if (c != '\\') { sb.append(c); continue; }
            if (i >= src.length()) throw err("bad escape");
            char e = src.charAt(i++);
            switch (e) {
                case '"': sb.append('"'); break;
                case '\\': sb.append('\\'); break;
                case '/': sb.append('/'); break;
                case 'b': sb.append('\b'); break;
                case 'f': sb.append('\f'); break;
                case 'n': sb.append('\n'); break;
                case 'r': sb.append('\r'); break;
                case 't': sb.append('\t'); break;
                case 'u':
                    if (i + 4 > src.length()) throw err("bad \\u escape");
                    sb.append((char) Integer.parseInt(src.substring(i, i + 4), 16));
                    i += 4;
                    break;
                default: throw err("bad escape \\" + e);
            }
        }
    }

    private Object number() {
        int start = i;
        while (i < src.length()) {
            char c = src.charAt(i);
            if ((c >= '0' && c <= '9') || c == '-' || c == '+' || c == '.' || c == 'e' || c == 'E') i++;
            else break;
        }
        if (start == i) throw err("unexpected character '" + src.charAt(i) + "'");
        String s = src.substring(start, i);
        if (s.indexOf('.') < 0 && s.indexOf('e') < 0 && s.indexOf('E') < 0) {
            try { return Long.valueOf(s); } catch (NumberFormatException ignored) { }
        }
        return Double.valueOf(s);
    }

    private void expect(String word) {
        if (!src.startsWith(word, i)) throw err("expected " + word);
        i += word.length();
    }

    private char peek() {
        if (i >= src.length()) throw err("unexpected end");
        return src.charAt(i);
    }

    private void ws() {
        while (i < src.length()) {
            char c = src.charAt(i);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t') i++;
            else break;
        }
    }

    private IllegalArgumentException err(String msg) {
        return new IllegalArgumentException("JSON: " + msg + " at " + i);
    }
}
