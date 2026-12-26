package com.bumptech.glide.load.model;

public interface ModelLoaderFactory<T, Y> {
    ModelLoader<T, Y> build(MultiModelLoaderFactory multiFactory);
    void teardown();
}
