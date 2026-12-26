package com.bumptech.glide.load;

import java.security.MessageDigest;

public interface Key {
    void updateDiskCacheKey(MessageDigest messageDigest);
}
