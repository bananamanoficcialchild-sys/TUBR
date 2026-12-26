package com.newtube.mobile;

import com.bumptech.glide.Priority;
import com.bumptech.glide.Registry;
import com.bumptech.glide.load.DataSource;
import com.bumptech.glide.load.Options;
import com.bumptech.glide.load.data.DataFetcher;
import com.bumptech.glide.load.model.GlideUrl;
import com.bumptech.glide.load.model.ModelLoader;
import com.bumptech.glide.load.model.ModelLoaderFactory;
import com.bumptech.glide.load.model.MultiModelLoaderFactory;
import com.liskovsoft.sharedutils.okhttp.OkHttpManager;

import java.io.IOException;
import java.io.InputStream;
import java.util.Map;

import okhttp3.Call;
import okhttp3.Callback;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.ResponseBody;

/**
 * Replaces Glide's default HttpURLConnection loader so all thumbnails (i.ytimg.com) and channel
 * avatars (yt3.ggpht.com) flow through OkHttpManager's shared client (Encrypted DoH + embedded
 * ciadpi DPI bypass + TLS Record-Layer Splitting when Anti-block is ON).
 */
public final class GlideOkHttpUrlLoader implements ModelLoader<GlideUrl, InputStream> {

    public static void register(Registry registry) {
        registry.replace(GlideUrl.class, InputStream.class, new Factory());
    }

    @Override
    public LoadData<InputStream> buildLoadData(GlideUrl model, int width, int height, Options options) {
        return new LoadData<>(model, new OkHttpStreamFetcher(model));
    }

    @Override
    public boolean handles(GlideUrl model) {
        return true;
    }

    public static final class Factory implements ModelLoaderFactory<GlideUrl, InputStream> {
        @Override
        public ModelLoader<GlideUrl, InputStream> build(MultiModelLoaderFactory multiFactory) {
            return new GlideOkHttpUrlLoader();
        }

        @Override
        public void teardown() {
        }
    }

    private static final class OkHttpStreamFetcher implements DataFetcher<InputStream>, Callback {
        private final GlideUrl mUrl;
        private volatile Call mCall;
        private InputStream mStream;
        private ResponseBody mResponseBody;
        private DataCallback<? super InputStream> mCallback;

        OkHttpStreamFetcher(GlideUrl url) {
            mUrl = url;
        }

        @Override
        public void loadData(Priority priority, DataCallback<? super InputStream> callback) {
            mCallback = callback;
            String urlStr = mUrl.toStringUrl();
            if (urlStr == null) {
                callback.onLoadFailed(new IOException("Empty GlideUrl"));
                return;
            }
            Request.Builder reqBuilder = new Request.Builder().url(urlStr).get();
            Map<String, String> headers = mUrl.getHeaders();
            if (headers != null) {
                for (Map.Entry<String, String> entry : headers.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        reqBuilder.addHeader(entry.getKey(), entry.getValue());
                    }
                }
            }
            OkHttpClient client = OkHttpManager.instance().getClient();
            Call call = client.newCall(reqBuilder.build());
            mCall = call;
            call.enqueue(this);
        }

        @Override
        public void onFailure(Call call, IOException e) {
            DataCallback<? super InputStream> cb = mCallback;
            if (cb != null) {
                cb.onLoadFailed(e);
            }
        }

        @Override
        public void onResponse(Call call, Response response) {
            DataCallback<? super InputStream> cb = mCallback;
            mResponseBody = response.body();
            if (response.isSuccessful() && mResponseBody != null) {
                mStream = mResponseBody.byteStream();
                if (cb != null) {
                    cb.onDataReady(mStream);
                }
            } else {
                int code = response.code();
                String msg = response.message();
                if (cb != null) {
                    cb.onLoadFailed(new IOException("HTTP " + code + (msg != null ? " " + msg : "")));
                }
            }
        }

        @Override
        public void cleanup() {
            if (mStream != null) {
                try {
                    mStream.close();
                } catch (IOException ignored) {
                }
                mStream = null;
            }
            if (mResponseBody != null) {
                try {
                    mResponseBody.close();
                } catch (Throwable ignored) {
                }
                mResponseBody = null;
            }
            mCallback = null;
        }

        @Override
        public void cancel() {
            Call call = mCall;
            if (call != null) {
                call.cancel();
            }
        }

        @Override
        public Class<InputStream> getDataClass() {
            return InputStream.class;
        }

        @Override
        public DataSource getDataSource() {
            return DataSource.REMOTE;
        }
    }
}
