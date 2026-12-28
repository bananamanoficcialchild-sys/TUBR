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

    public int getInt(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof Number) return ((Number) v).intValue();
        if (v instanceof String) {
            try { return Integer.parseInt((String) v); } catch (NumberFormatException ignored) {}
        }
        throw new JSONException("Value for " + name + " is not int");
    }

    public String getString(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof String) return (String) v;
        throw new JSONException("Value for " + name + " is not String");
    }

    public JSONArray getJSONArray(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof JSONArray) return (JSONArray) v;
        throw new JSONException("Value for " + name + " is not JSONArray");
    }

    public JSONObject getJSONObject(String name) throws JSONException {
        Object v = get(name);
        if (v instanceof JSONObject) {
            return (JSONObject) v;
        }
        throw new JSONException("Value for " + name + " is not JSONObject");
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

    public String toString(int indentFactor) throws JSONException {
        return toString();
    }

    @Override
    public String toString() {
        if (mMap.isEmpty()) {
            return "{}";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('{');
        int i = 0;
        for (Map.Entry<String, Object> e : mMap.entrySet()) {
            if (i++ > 0) sb.append(',');
            sb.append(quote(e.getKey())).append(':');
            Object v = e.getValue();
            if (v == null) sb.append("null");
            else if (v instanceof String) sb.append(quote((String) v));
            else sb.append(String.valueOf(v));
        }
        sb.append('}');
        return sb.toString();
    }

    static String quote(String s) {
        StringBuilder sb = new StringBuilder(s.length() + 2);
        sb.append('"');
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '"') sb.append('\\').append(c);
            else if (c == '\n') sb.append("\\n");
            else if (c == '\r') sb.append("\\r");
            else if (c == '\t') sb.append("\\t");
            else sb.append(c);
        }
        sb.append('"');
        return sb.toString();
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
                skipWs();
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
                skipWs();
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
                    if (e == 'n') sb.append('\n');
                    else if (e == 'r') sb.append('\r');
                    else if (e == 't') sb.append('\t');
                    else sb.append(e);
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
            if (c == '"') return parseString();
            if (c == '{') return parseObject();
            if (c == '[') return parseArray();
            if (s.startsWith("true", pos)) { pos += 4; return Boolean.TRUE; }
            if (s.startsWith("false", pos)) { pos += 5; return Boolean.FALSE; }
            if (s.startsWith("null", pos)) { pos += 4; return null; }
            int start = pos;
            while (!eof()) {
                char ch = s.charAt(pos);
                if ((ch >= '0' && ch <= '9') || ch == '-' || ch == '+') pos++;
                else break;
            }
            if (start == pos) throw new JSONException("Unexpected char '" + c + "' at " + pos);
            return Long.valueOf(s.substring(start, pos));
        }
    }
}
