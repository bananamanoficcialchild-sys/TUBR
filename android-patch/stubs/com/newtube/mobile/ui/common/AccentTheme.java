package com.newtube.mobile.ui.common;

import android.content.Context;

public final class AccentTheme {
    public static final class Palette {
        public final int id;
        public final String name;
        public final String description;
        public final int accentPrimary;
        public final int accentBright;
        public final int accentDeep;
        public final int accentLightTint;
        public final int introDarkBackdrop;
        public final int introLightBackdrop;
        public final int overlayStyleRes;

        public Palette(int id, String name, String description,
                       int accentPrimary, int accentBright, int accentDeep,
                       int accentLightTint, int introDarkBackdrop,
                       int introLightBackdrop, int overlayStyleRes) {
            throw new UnsupportedOperationException();
        }
    }

    public static Palette resolveCurrent(Context context) {
        throw new UnsupportedOperationException();
    }
}
