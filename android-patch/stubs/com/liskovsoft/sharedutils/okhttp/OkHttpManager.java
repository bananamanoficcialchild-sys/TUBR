package com.liskovsoft.sharedutils.okhttp;

import okhttp3.OkHttpClient;

public class OkHttpManager {
    public static OkHttpManager instance() { return null; }
    public synchronized OkHttpClient getClient() { return null; }
    public static synchronized void evictConnections() {}
    public static void unhold() {}
}
