package org.json;

import java.util.ArrayList;
import java.util.List;

public class JSONArray {
    private final List<Object> mList = new ArrayList<>();

    public JSONArray() {
    }

    public JSONArray put(Object value) {
        mList.add(value);
        return this;
    }

    public int length() {
        return mList.size();
    }

    public Object get(int index) throws JSONException {
        if (index < 0 || index >= mList.size()) {
            throw new JSONException("Index out of bounds: " + index);
        }
        return mList.get(index);
    }

    public String getString(int index) throws JSONException {
        Object v = get(index);
        if (v instanceof String) {
            return (String) v;
        }
        throw new JSONException("Value is not a String at " + index);
    }

    public JSONObject getJSONObject(int index) throws JSONException {
        Object v = get(index);
        if (v instanceof JSONObject) {
            return (JSONObject) v;
        }
        throw new JSONException("Value is not a JSONObject at " + index);
    }

    @Override
    public String toString() {
        return toString(0, 0);
    }

    public String toString(int indentSpaces) throws JSONException {
        return toString(indentSpaces, 0);
    }

    String toString(int indentSpaces, int depth) {
        if (mList.isEmpty()) {
            return "[]";
        }
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        String childIndent = JSONObject.spaces(indentSpaces * (depth + 1));
        for (int i = 0; i < mList.size(); i++) {
            if (i > 0) sb.append(',');
            if (indentSpaces > 0) sb.append('\n').append(childIndent);
            sb.append(JSONObject.valueToString(mList.get(i), indentSpaces, depth + 1));
        }
        if (indentSpaces > 0) sb.append('\n').append(JSONObject.spaces(indentSpaces * depth));
        sb.append(']');
        return sb.toString();
    }
}
