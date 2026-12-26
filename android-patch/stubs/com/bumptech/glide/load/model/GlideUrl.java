package com.bumptech.glide.load.model;

import com.bumptech.glide.load.Key;
import java.security.MessageDigest;
import java.util.Map;

public class GlideUrl implements Key {
    public String toStringUrl() { return null; }
    public Map<String, String> getHeaders() { return null; }
    @Override public void updateDiskCacheKey(MessageDigest messageDigest) {}
}
