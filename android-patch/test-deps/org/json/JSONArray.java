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

    @Override
    public String toString() {
        StringBuilder sb = new StringBuilder();
        sb.append('[');
        for (int i = 0; i < mList.size(); i++) {
            if (i > 0) sb.append(',');
            Object v = mList.get(i);
            if (v == null) sb.append("null");
            else if (v instanceof String) sb.append(JSONObject.quote((String) v));
            else sb.append(String.valueOf(v));
        }
        sb.append(']');
        return sb.toString();
    }
}
