package com.newtube.mobile.ui.settings;

import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntFunction;
import java.util.function.Supplier;

public final class SettingsRow {
    public static final class Option {
        final CharSequence description;
        final CharSequence label;
        final Object value;

        public Option(CharSequence label, CharSequence description, Object value) {
            this.label = label;
            this.description = description;
            this.value = value;
        }
    }

    public interface Action {
        void run(SettingsPageFragment settingsPageFragment);
    }

    public interface Toggle {
        void set(boolean on);
    }

    int kind;
    CharSequence title;
    Supplier<CharSequence> summary;
    List<Option> options;
    IntFunction<CharSequence> sliderFormatter;
    String searchKeywords;

    public static SettingsRow divider() {
        return null;
    }

    public static SettingsRow header(CharSequence title) {
        return null;
    }

    public static SettingsRow action(CharSequence title, CharSequence summary, Action action) {
        return null;
    }

    public static SettingsRow toggle(CharSequence title, CharSequence summary, BooleanSupplier checked, Toggle toggle) {
        return null;
    }

    public SettingsRow keywords(CharSequence words) {
        return this;
    }
}
