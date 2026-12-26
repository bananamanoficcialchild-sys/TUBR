package com.bumptech.glide.load.data;

import com.bumptech.glide.Priority;
import com.bumptech.glide.load.DataSource;

public interface DataFetcher<T> {
    interface DataCallback<T> {
        void onDataReady(T data);
        void onLoadFailed(Exception e);
    }

    void loadData(Priority priority, DataCallback<? super T> callback);
    void cleanup();
    void cancel();
    Class<T> getDataClass();
    DataSource getDataSource();
}
