package com.newtube.mobile.ui.common;

/**
 * Compile-time / patch-time build flags. Normal public releases keep {@link #isDeveloperBuild()}
 * returning {@code false}. Passing {@code --developer-build} to {@code patch_apk.py} flips it to
 * {@code true} in the smali bytecode so experimental benchmark tools and developer-only defaults
 * are enabled exclusively in developer builds.
 */
public final class AntiBlockBuildFlags {
    private AntiBlockBuildFlags() {
    }

    public static boolean isDeveloperBuild() {
        return false;
    }
}
