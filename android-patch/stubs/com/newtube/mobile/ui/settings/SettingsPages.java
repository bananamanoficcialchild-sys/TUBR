package com.newtube.mobile.ui.settings;

import java.util.List;

public final class SettingsPages {
    public static final class Page {
        final List<SettingsRow> rows;
        final CharSequence title;

        public Page(CharSequence title, List<SettingsRow> rows) {
            this.title = title;
            this.rows = rows;
        }
    }
}
