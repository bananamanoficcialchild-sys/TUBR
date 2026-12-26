package com.newtube.mobile.ui.settings;

import android.content.Context;
import android.os.Build;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.IntFunction;
import java.util.function.Supplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Translates every visible Settings page title, row title, dynamic summary, choice dialog
 * option, slider formatter, and search quick-suggestion chip into the active language using
 * JSON dictionaries bundled under assets/tubr_settings_i18n/<lang>.json.
 */
public final class SettingsTranslator {
    private static final Set<String> SUPPORTED = Set.of(
            "ru", "uk", "de", "fr", "es", "pt", "it", "pl", "zh", "ja", "ko", "tr", "ar", "hi"
    );
    private static final Map<String, Map<String, String>> CACHE = new ConcurrentHashMap<>();

    private SettingsTranslator() {
    }

    /**
     * Pure JVM-testable translation engine (no Android imports).
     */
    public static final class Policy {
        private static final Pattern ON_N_SHOWN = Pattern.compile("^On \\u00b7 (\\d+) shown$");
        private static final Pattern PREVIEW_ALL_N = Pattern.compile("^Preview all (\\d+) sounds & vibrations$");
        private static final Pattern N_OF_5_PLACES = Pattern.compile("^(\\d+) of 5 places on$");
        private static final Pattern CHECKED_DAYS_AGO = Pattern.compile("^Checked (\\d+)d ago$");
        private static final Pattern PROFILE_WEEKLY = Pattern.compile("^Profile: (.+?) \\u00b7 (.+?) \\(weekly\\)$");
        private static final Pattern DETECTED_CPU = Pattern.compile("^Detected processor: (.+?) \\(Recommended: ([^)]+)\\)$");
        private static final Pattern TEMP_BATTERY = Pattern.compile("^Temporarily scaled to (.+?) for Battery Saver\\.$");
        private static final Pattern TEMP_THERMAL = Pattern.compile("^Temporarily scaled to (.+?) due to device temperature\\.$");
        private static final Pattern CORES = Pattern.compile("^(\\d+) cores$");
        private static final Pattern GB_RAM = Pattern.compile("^([0-9.]+) GB RAM$");
        private static final Pattern RIPPLES_VAL = Pattern.compile("^Ripples: (.+)$");
        private static final Pattern ANIM_VAL = Pattern.compile("^Anim: (.+)$");
        private static final Pattern LYRICS_STATS = Pattern.compile("^On \\u00b7 (\\d+) tracks \\u00b7 ([0-9.]+)% match \\u00b7 (\\d+) words fixed$");
        private static final Pattern NEWTUBE_RE = Pattern.compile("new\\s*tube", Pattern.CASE_INSENSITIVE);

        private Policy() {
        }

        public static String translateWithMap(String text, Map<String, String> dict) {
            if (text == null || text.isEmpty() || dict == null || dict.isEmpty()) {
                return text;
            }
            // Fast path: exact match
            String exact = dict.get(text);
            if (exact != null) {
                return exact;
            }
            // Normalize legacy brand spelling just in case
            if (NEWTUBE_RE.matcher(text).find()) {
                String norm = NEWTUBE_RE.matcher(text).replaceAll("Tubr");
                String normExact = dict.get(norm);
                if (normExact != null) {
                    return normExact;
                }
                text = norm;
            }
            // Multi-line text (e.g. device processor info + Battery Saver / thermal notice)
            if (text.indexOf('\n') >= 0) {
                String[] lines = text.split("\n", -1);
                StringBuilder sb = new StringBuilder();
                boolean changed = false;
                for (int i = 0; i < lines.length; i++) {
                    if (i > 0) sb.append('\n');
                    String tr = translateSingleLine(lines[i], dict);
                    if (!tr.equals(lines[i])) changed = true;
                    sb.append(tr);
                }
                return changed ? sb.toString() : text;
            }
            return translateSingleLine(text, dict);
        }

        private static String translateSingleLine(String text, Map<String, String> dict) {
            if (text.isEmpty()) {
                return text;
            }
            String exact = dict.get(text);
            if (exact != null) {
                return exact;
            }

            // Full-line dynamic templates (must run before ' · ' split)
            Matcher m;

            m = LYRICS_STATS.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_LYRICS_STATS");
                if (fmt != null) {
                    return safeFormat(fmt, m.group(1), m.group(2), m.group(3));
                }
            }

            m = PROFILE_WEEKLY.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_PROFILE_WEEKLY");
                if (fmt != null) {
                    String checked = translateSingleLine(m.group(2), dict);
                    return safeFormat(fmt, m.group(1), checked);
                }
            }

            m = ON_N_SHOWN.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_ON_N_SHOWN");
                if (fmt != null) {
                    return safeFormat(fmt, m.group(1));
                }
            }

            m = PREVIEW_ALL_N.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_PREVIEW_ALL_N");
                if (fmt != null) {
                    return safeFormat(fmt, m.group(1));
                }
            }

            m = DETECTED_CPU.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_DETECTED_PROCESSOR");
                if (fmt != null) {
                    String tier = translateSegment(m.group(2), dict);
                    return safeFormat(fmt, m.group(1), tier);
                }
            }

            m = TEMP_BATTERY.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_TEMP_BATTERY");
                if (fmt != null) {
                    return safeFormat(fmt, translateSegment(m.group(1), dict));
                }
            }

            m = TEMP_THERMAL.matcher(text);
            if (m.matches()) {
                String fmt = dict.get("__FMT_TEMP_THERMAL");
                if (fmt != null) {
                    return safeFormat(fmt, translateSegment(m.group(1), dict));
                }
            }

            // Composite " · " separated strings
            if (text.contains(" \u00b7 ")) {
                String[] parts = text.split(" \\u00b7 ", -1);
                StringBuilder sb = new StringBuilder();
                boolean changed = false;
                for (int i = 0; i < parts.length; i++) {
                    if (i > 0) sb.append(" \u00b7 ");
                    String tr = translateSegment(parts[i], dict);
                    if (!tr.equals(parts[i])) changed = true;
                    sb.append(tr);
                }
                return changed ? sb.toString() : text;
            }

            return translateSegment(text, dict);
        }

        private static String translateSegment(String seg, Map<String, String> dict) {
            if (seg == null || seg.isEmpty()) {
                return seg;
            }
            String exact = dict.get(seg);
            if (exact != null) {
                return exact;
            }
            Matcher m;

            m = N_OF_5_PLACES.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_N_OF_5_PLACES");
                if (fmt != null) return safeFormat(fmt, m.group(1));
            }
            if ("sound-reactive".equals(seg)) {
                String sr = dict.get("__FMT_SOUND_REACTIVE");
                if (sr != null) return sr;
            }
            m = CHECKED_DAYS_AGO.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_CHECKED_N_D_AGO");
                if (fmt == null) fmt = dict.get("__FMT_CHECKED_DAYS_AGO");
                if (fmt != null) return safeFormat(fmt, m.group(1));
            }
            m = CORES.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_CORES");
                if (fmt != null) return safeFormat(fmt, m.group(1));
            }
            m = GB_RAM.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_GB_RAM");
                if (fmt != null) return safeFormat(fmt, m.group(1));
            }
            m = RIPPLES_VAL.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_RIPPLES_VAL");
                if (fmt != null) return safeFormat(fmt, translateSegment(m.group(1), dict));
            }
            m = ANIM_VAL.matcher(seg);
            if (m.matches()) {
                String fmt = dict.get("__FMT_ANIM_VAL");
                if (fmt != null) return safeFormat(fmt, translateSegment(m.group(1), dict));
            }
            return seg;
        }

        private static String safeFormat(String fmt, Object... args) {
            try {
                return String.format(Locale.ROOT, fmt, args);
            } catch (Throwable ignored) {
                return fmt;
            }
        }
    }

    public static SettingsPages.Page translatePage(Context context, SettingsPages.Page page) {
        if (context == null || page == null) {
            return page;
        }
        String lang = resolveLanguage(context);
        if (lang == null) {
            return page;
        }
        Map<String, String> dict = loadDict(context, lang);
        if (dict == null || dict.isEmpty()) {
            return page;
        }

        CharSequence newPageTitle = translateCharSeq(page.title, dict);
        if (page.rows != null) {
            for (SettingsRow row : page.rows) {
                if (row == null) continue;
                CharSequence origTitle = row.title;
                CharSequence trTitle = translateCharSeq(origTitle, dict);
                if (origTitle != null) {
                    String extra = origTitle.toString();
                    if (trTitle != null && !trTitle.toString().equals(extra)) {
                        extra = extra + " " + trTitle.toString();
                    }
                    row.searchKeywords = (row.searchKeywords == null || row.searchKeywords.isEmpty())
                            ? extra
                            : row.searchKeywords + " " + extra;
                }
                row.title = trTitle;

                if (row.summary != null) {
                    final Supplier<CharSequence> origSummary = row.summary;
                    final Map<String, String> dRef = dict;
                    row.summary = () -> translateCharSeq(origSummary.get(), dRef);
                }

                if (row.options != null && !row.options.isEmpty()) {
                    List<SettingsRow.Option> newOpts = new ArrayList<>(row.options.size());
                    for (SettingsRow.Option o : row.options) {
                        if (o == null) {
                            newOpts.add(null);
                            continue;
                        }
                        newOpts.add(new SettingsRow.Option(
                                translateCharSeq(o.label, dict),
                                translateCharSeq(o.description, dict),
                                o.value
                        ));
                    }
                    row.options = newOpts;
                }

                if (row.sliderFormatter != null) {
                    final IntFunction<CharSequence> origFmt = row.sliderFormatter;
                    final Map<String, String> dRef = dict;
                    row.sliderFormatter = v -> translateCharSeq(origFmt.apply(v), dRef);
                }
            }
        }
        return new SettingsPages.Page(newPageTitle, page.rows);
    }

    public static String[] translateArray(Context context, String[] items) {
        if (context == null || items == null || items.length == 0) {
            return items;
        }
        String lang = resolveLanguage(context);
        if (lang == null) {
            return items;
        }
        Map<String, String> dict = loadDict(context, lang);
        if (dict == null || dict.isEmpty()) {
            return items;
        }
        String[] out = new String[items.length];
        for (int i = 0; i < items.length; i++) {
            out[i] = items[i] == null ? null : Policy.translateWithMap(items[i], dict);
        }
        return out;
    }

    public static CharSequence translateText(Context context, CharSequence text) {
        if (context == null || text == null || text.length() == 0) {
            return text;
        }
        String lang = resolveLanguage(context);
        if (lang == null) {
            return text;
        }
        Map<String, String> dict = loadDict(context, lang);
        return translateCharSeq(text, dict);
    }

    private static CharSequence translateCharSeq(CharSequence cs, Map<String, String> dict) {
        if (cs == null || cs.length() == 0 || dict == null || dict.isEmpty()) {
            return cs;
        }
        String src = cs.toString();
        String tr = Policy.translateWithMap(src, dict);
        return tr.equals(src) ? cs : tr;
    }

    private static String resolveLanguage(Context context) {
        try {
            if (context.getResources() != null && context.getResources().getConfiguration() != null) {
                Locale loc = Build.VERSION.SDK_INT >= 24
                        ? context.getResources().getConfiguration().getLocales().get(0)
                        : context.getResources().getConfiguration().locale;
                if (loc != null && loc.getLanguage() != null && !loc.getLanguage().isEmpty()) {
                    String lang = loc.getLanguage().toLowerCase(Locale.ROOT);
                    if (SUPPORTED.contains(lang)) {
                        return lang;
                    }
                    return null;
                }
            }
        } catch (Throwable ignored) {
        }
        Locale def = Locale.getDefault();
        if (def != null && def.getLanguage() != null) {
            String lang = def.getLanguage().toLowerCase(Locale.ROOT);
            if (SUPPORTED.contains(lang)) {
                return lang;
            }
        }
        return null;
    }

    private static Map<String, String> loadDict(Context context, String lang) {
        Map<String, String> cached = CACHE.get(lang);
        if (cached != null) {
            return cached;
        }
        try (InputStream is = context.getAssets().open("tubr_settings_i18n/" + lang + ".json")) {
            ByteArrayOutputStream baos = new ByteArrayOutputStream(8192);
            byte[] buf = new byte[4096];
            int n;
            while ((n = is.read(buf)) >= 0) {
                baos.write(buf, 0, n);
            }
            JSONObject obj = new JSONObject(baos.toString(StandardCharsets.UTF_8.name()));
            Map<String, String> map = new HashMap<>(obj.length() * 2);
            Iterator<String> keys = obj.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                String v = obj.optString(k, null);
                if (v != null && !v.isEmpty()) {
                    map.put(k, v);
                }
            }
            CACHE.put(lang, map);
            return map;
        } catch (Throwable ignored) {
            Map<String, String> empty = new HashMap<>();
            CACHE.put(lang, empty);
            return empty;
        }
    }
}
