package com.bumptech.glide;

import com.bumptech.glide.load.model.ModelLoaderFactory;

public class Registry {
    public <Model, Data> Registry replace(Class<Model> modelClass, Class<Data> dataClass, ModelLoaderFactory<? extends Model, ? extends Data> factory) {
        return this;
    }
}
