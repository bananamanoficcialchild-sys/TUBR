package org.json;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;

public class JSONObject {
    private final Map<String, Object> mMap = new LinkedHashMap<>();

    public JSONObject() {
    }

    public JSONObject(String source) throws JSONException {
        Parser p = new Parser(source);
        JSONObject parsed = p.parseObject();
        p.skipWs();
        if (!p.eof()) {
            throw new JSONException("Trailing characters at " + p.pos);
        }
        mMap.putAll(parsed.mMap);
    }

    public boolean has(String name) {
        return mMap.containsKey(name);
    }

    public JSONObject put(String name, Object value) throws JSONException {
        if (name == null) {
            throw new JSONException("Null key");
        }
        if (value == null) {
            mMap.remove(name);
        } else {
            mMap.put(name, value);
        }
        return this;
    }

    public JSONObject put(String name, int value) throws JSONException {
        return put(name, Integer.valueOf(value));
    }

    public JSONObject put(String name, long value) throws JSONException {
        return put(name, Long.valueOf(value));
    }

    public JSONObject put(String name, boolean value) throws JSONException {
        return put(name, Boolean.valueOf(value));
    }

    public Object get(String name) throws JSONException {
        if (!mMap.containsKey(name)) {
            throw new JSONException("No value for " + name);
        }
        return mMap.get(name);
    }

    public String getString(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof String) {
            return (String) v;
        }
        throw new JSONException("Value for " + name + " is not String");
    }

    public int getInt(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        throw new JSONException("Value for " + name + " is not int");
    }

    public boolean getBoolean(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        throw new JSONException("Value for " + name + " is not boolean");
    }

    public JSONObject getJSONObject(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof JSONObject) {
            return (JSONObject) v;
        }
        throw new JSONException("Value for " + name + " is not JSONObject");
    }

    public JSONArray getJSONArray(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof JSONArray) {
            return (JSONArray) v;
        }
        throw new JSONException("Value for " + name + " is not JSONArray");
    }

    public JSONObject optJSONObject(String name) {
        Object v = mMap.get(name);
        return (v instanceof JSONObject) ? (JSONObject) v : null;
    }

    public JSONArray optJSONArray(String name) {
        Object v = mMap.get(name);
        return (v instanceof JSONArray) ? (JSONArray) v : null;
    }

    public String optString(String name, String fallback) {
        Object v = mMap.get(name);
        if (v == null) {
            return fallback;
        }
        return String.valueOf(v);
    }

    public int optInt(String name, int fallback) {
        Object v = mMap.get(name);
        if (v instanceof Number) {
            return ((Number) v).intValue();
        }
        if (v instanceof String) {
            try {
                return Integer.parseInt((String) v);
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
    }

    public boolean optBoolean(String name, boolean fallback) {
        Object v = mMap.get(name);
        if (v instanceof Boolean) {
            return (Boolean) v;
        }
        if (v instanceof String) {
            return Boolean.parseBoolean((String) v);
        }
        return fallback;
    }

    public Iterator<String> keys() {
        return mMap.keySet().iterator();
    }

    @Override
    public String toString() {
        return toString(0, 0);
    }

    public String toString(int indentSpaces) throws JSONException {
        return toString(indentSpaces, 0);
    }

    String toString(int indentSpaces, int depth) {
        if (mMap.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        String childIndent = spaces(indentSpaces * (depth + 1));
        int i = 0;
        for (Map.Entry<String, Object> e : mMap.entrySet()) {
            if (i++ > 0) sb.append(',');
            if (indentSpaces > 0) sb.append('\n').append(childIndent);
            sb.append(quote(e.getKey())).append(':');
            if (indentSpaces > 0) sb.append(' ');
            sb.append(valueToString(e.getValue(), indentSpaces, depth + 1));
        }
        if (indentSpaces > 0) sb.append('\n').append(spaces(indentSpaces * depth));
        sb.append('}');
        return sb.toString();
    }

    static String spaces(int n) {
        if (n <= 0) return "";
        StringBuilder sb = new StringBuilder(n);
        for (int i = 0; i < n; i++) sb.append(' ');
        return sb.toString();
    }

    static String quote(String s) {
        if (s == null) return "null";
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            switch (c) {
                case '\\': sb.append("\\\\"); break;
                case '"': sb.append("\\\""); break;
                case '\n': sb.append("\\n"); break;
                case '\r': sb.append("\\r"); break;
                case '\t': sb.append("\\t"); break;
                default:
                    if (c < 0x20) {
                        sb.append(String.format("\\u%04x", (int) c));
                    } else {
                        sb.append(c);
                    }
            }
        }
        sb.append('"');
        return sb.toString();
    }

    static String valueToString(Object v, int indentSpaces, int depth) {
        if (v == null) return "null";
        if (v instanceof JSONObject) return ((JSONObject) v).toString(indentSpaces, depth);
        if (v instanceof JSONArray) return ((JSONArray) v).toString(indentSpaces, depth);
        if (v instanceof String) return quote((String) v);
        return String.valueOf(v);
    }

    private static final class Parser {
        final String s;
        int pos;

        Parser(String s) {
            this.s = s == null ? "" : s;
        }

        boolean eof() {
            return pos >= s.length();
        }

        void skipWs() {
            while (!eof()) {
                char c = s.charAt(pos);
                if (c == ' ' || c == '\t' || c == '\n' || c == '\r') pos++;
                else break;
            }
        }

        char expect(char ch) throws JSONException {
            skipWs();
            if (eof() || s.charAt(pos) != ch) {
                throw new JSONException("Expected '" + ch + "' at " + pos);
            }
            return s.charAt(pos++);
        }

        JSONObject parseObject() throws JSONException {
            JSONObject obj = new JSONObject();
            expect('{');
            skipWs();
            if (!eof() && s.charAt(pos) == '}') {
                pos++;
                return obj;
            }
            while (true) {
                skipWs();
                String key = parseString();
                expect(':');
                Object val = parseValue();
                obj.put(key, val);
                skipWs();
                if (eof()) throw new JSONException("Unterminated object");
                char c = s.charAt(pos++);
                if (c == '}') return obj;
                if (c != ',') throw new JSONException("Expected ',' or '}' at " + (pos - 1));
            }
        }

        JSONArray parseArray() throws JSONException {
            JSONArray arr = new JSONArray();
            expect('[');
            skipWs();
            if (!eof() && s.charAt(pos) == ']') {
                pos++;
                return arr;
            }
            while (true) {
                arr.put(parseValue());
                skipWs();
                if (eof()) throw new JSONException("Unterminated array");
                char c = s.charAt(pos++);
                if (c == ']') return arr;
                if (c != ',') throw new JSONException("Expected ',' or ']' at " + (pos - 1));
            }
        }

        String parseString() throws JSONException {
            expect('"');
            StringBuilder sb = new StringBuilder();
            while (!eof()) {
                char c = s.charAt(pos++);
                if (c == '"') return sb.toString();
                if (c == '\\') {
                    if (eof()) throw new JSONException("Unterminated escape");
                    char e = s.charAt(pos++);
                    switch (e) {
                        case '"': sb.append('"'); break;
                        case '\\': sb.append('\\'); break;
                        case '/': sb.append('/'); break;
                        case 'n': sb.append('\n'); break;
                        case 'r': sb.append('\r'); break;
                        case 't': sb.append('\t'); break;
                        case 'u':
                            if (pos + 4 > s.length()) throw new JSONException("Short \\u escape");
                            sb.append((char) Integer.parseInt(s.substring(pos, pos + 4), 16));
                            pos += 4;
                            break;
                        default:
                            sb.append(e);
                    }
                } else {
                    sb.append(c);
                }
            }
            throw new JSONException("Unterminated string");
        }

        Object parseValue() throws JSONException {
            skipWs();
            if (eof()) throw new JSONException("Unexpected EOF");
            char c = s.charAt(pos);
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (c == '"') return parseString();
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            int start = pos;
            while (!eof()) {
                char ch = s.charAt(pos);
                if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+' || ch == '.' || ch == 'e' || ch == 'E') {
                    pos++;
                } else {
                    break;
                }
            }
            String num = s.substring(start, pos);
            if (num.isEmpty()) throw new JSONException("Unexpected char '" + c + "' at " + pos);
            if (num.indexOf('.') >= 0 || num.indexOf('e') >= 0 || num.indexOf('E') >= 0) {
                return Double.valueOf(num);
            }
            return Long.valueOf(num);
        }
    }
}
