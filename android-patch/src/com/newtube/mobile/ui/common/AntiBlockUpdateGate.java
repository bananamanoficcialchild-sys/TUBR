package com.newtube.mobile.ui.common;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.Iterator;

/**
 * Gates Anti-block-only app updates in {@code newtube.json} behind the user's Anti-block toggle
 * using a dedicated {@code antiBlockHash} tag.
 *
 * <ul>
 *   <li><b>Pattern A (recommended, backwards-compatible):</b> Public release stays at top level of
 *       {@code newtube.json}; an Anti-block-only release is attached under {@code package.antiblock}
 *       with a non-empty {@code antiBlockHash}, {@code versionName}, {@code versionCode},
 *       {@code changelog}, and {@code downloadUrlList*}. Only users with Anti-block enabled see
 *       that release (and only if it is newer than both their installed app and the public release).
 *       Older installs automatically ignore {@code package.antiblock}.</li>
 *   <li><b>Pattern B (fallback):</b> If {@code package.antiBlockOnly} is {@code true} (or a
 *       release entry sets {@code antiBlockOnly: true}), users with Anti-block disabled do not get
 *       notified and stay quietly at "up to date" until a public update arrives.</li>
 * </ul>
 */
public final class AntiBlockUpdateGate {
    private static final String KEY_PACKAGE = "package";
    private static final String KEY_ANTIBLOCK = "antiblock";
    private static final String KEY_HASH = "antiBlockHash";
    private static final String KEY_ONLY = "antiBlockOnly";
    private static final String KEY_DEVELOPER = "developer";
    private static final String KEY_DEV_HASH = "devHash";
    private static final String KEY_DEV_ONLY = "developerOnly";
    private static final String KEY_VERSION_CODE = "versionCode";
    private static final String KEY_VERSION_NAME = "versionName";
    private static final String KEY_CHANGELOG = "changelog";

    private AntiBlockUpdateGate() {
    }

    public static JSONObject transformManifest(Context context, JSONObject jo, int currentAppVersion) {
        boolean abEnabled = false;
        boolean devEnabled = false;
        try {
            if (context != null) {
                abEnabled = AntiBlockPrefs.isEnabled(context);
                devEnabled = AntiBlockPrefs.isDeveloperUpdatesEnabled(context);
            }
        } catch (Throwable ignored) {
            abEnabled = false;
            devEnabled = false;
        }
        return transformManifest(jo, currentAppVersion, abEnabled, devEnabled);
    }

    public static JSONObject transformManifest(JSONObject jo, int currentAppVersion, boolean antiBlockEnabled) {
        return transformManifest(jo, currentAppVersion, antiBlockEnabled, false);
    }

    public static JSONObject transformManifest(
            JSONObject jo, int currentAppVersion, boolean antiBlockEnabled, boolean developerUpdatesEnabled) {
        if (jo == null) {
            return null;
        }
        try {
            JSONObject pkg = jo.optJSONObject(KEY_PACKAGE);
            if (pkg == null) {
                return jo;
            }

            int highestPublic = findHighestPublicVersionCode(jo);

            // Priority 1: Developer experimental channel (package.developer gated by devHash).
            JSONObject dev = pkg.optJSONObject(KEY_DEVELOPER);
            if (dev != null && developerUpdatesEnabled) {
                String devHash = dev.optString(KEY_DEV_HASH, "");
                int devVerCode = dev.optInt(KEY_VERSION_CODE, -1);
                String devVerName = dev.optString(KEY_VERSION_NAME, "");
                if (!devHash.isEmpty()
                        && !devVerName.isEmpty()
                        && devVerCode > currentAppVersion
                        && devVerCode > highestPublic) {
                    return promoteChannelRelease(jo, dev, devVerName, devVerCode, KEY_DEV_HASH, devHash, KEY_DEV_ONLY);
                }
            }

            // Priority 2: Nested package.antiblock gated by antiBlockHash.
            JSONObject ab = pkg.optJSONObject(KEY_ANTIBLOCK);
            if (ab != null && antiBlockEnabled) {
                String hash = ab.optString(KEY_HASH, "");
                int abVerCode = ab.optInt(KEY_VERSION_CODE, -1);
                String abVerName = ab.optString(KEY_VERSION_NAME, "");
                if (!hash.isEmpty()
                        && !abVerName.isEmpty()
                        && abVerCode > currentAppVersion
                        && abVerCode > highestPublic) {
                    return promoteChannelRelease(jo, ab, abVerName, abVerCode, KEY_HASH, hash, KEY_ONLY);
                }
            }

            JSONObject result = jo;

            // Pattern B safety for developer-only entries when developer toggle is OFF.
            if (!developerUpdatesEnabled) {
                boolean topLevelDevOnly = pkg.optBoolean(KEY_DEV_ONLY, false)
                        || (pkg.has(KEY_DEV_HASH)
                        && !pkg.optString(KEY_DEV_HASH, "").isEmpty()
                        && pkg.optBoolean(KEY_DEV_ONLY, true));
                if (topLevelDevOnly) {
                    return clampAllVersionsTo(result, currentAppVersion);
                }
                if (hasAnyFlaggedRelease(result, KEY_DEV_ONLY)) {
                    result = filterOutFlaggedReleases(result, KEY_DEV_ONLY, currentAppVersion);
                }
            }

            // Pattern B safety for anti-block-only entries when anti-block is OFF.
            if (!antiBlockEnabled) {
                boolean topLevelOnly = pkg.optBoolean(KEY_ONLY, false)
                        || (pkg.has(KEY_HASH)
                        && !pkg.optString(KEY_HASH, "").isEmpty()
                        && pkg.optBoolean(KEY_ONLY, true));
                if (topLevelOnly) {
                    return clampAllVersionsTo(result, currentAppVersion);
                }
                if (hasAnyFlaggedRelease(result, KEY_ONLY)) {
                    result = filterOutFlaggedReleases(result, KEY_ONLY, currentAppVersion);
                }
            }

            return result;
        } catch (JSONException ignored) {
            return jo;
        }
    }

    private static int findHighestPublicVersionCode(JSONObject jo) {
        int max = -1;
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (KEY_PACKAGE.equals(key)) {
                continue;
            }
            JSONObject entry = jo.optJSONObject(key);
            if (entry != null
                    && !entry.optBoolean(KEY_ONLY, false)
                    && !entry.optBoolean(KEY_DEV_ONLY, false)) {
                int vc = entry.optInt(KEY_VERSION_CODE, -1);
                if (vc > max) {
                    max = vc;
                }
            }
        }
        return max;
    }

    private static JSONObject promoteChannelRelease(
            JSONObject original,
            JSONObject channelObj,
            String verName,
            int verCode,
            String hashKey,
            String hash,
            String onlyKey) throws JSONException {
        JSONObject result = new JSONObject();

        JSONObject chPkg = new JSONObject();
        chPkg.put(hashKey, hash);
        Iterator<String> chKeys = channelObj.keys();
        while (chKeys.hasNext()) {
            String k = chKeys.next();
            if (k.startsWith("downloadUrlList") || k.startsWith("downloadSize") || "downloadUrl".equals(k)) {
                chPkg.put(k, channelObj.get(k));
            }
        }
        result.put(KEY_PACKAGE, chPkg);

        JSONObject chRelease = new JSONObject();
        chRelease.put(KEY_VERSION_CODE, verCode);
        chRelease.put(hashKey, hash);
        chRelease.put(onlyKey, true);
        if (channelObj.has(KEY_CHANGELOG)) {
            chRelease.put(KEY_CHANGELOG, channelObj.get(KEY_CHANGELOG));
        } else {
            chRelease.put(KEY_CHANGELOG, new JSONArray());
        }
        Iterator<String> chKeys2 = channelObj.keys();
        while (chKeys2.hasNext()) {
            String k = chKeys2.next();
            if (k.startsWith("changelog_")) {
                chRelease.put(k, channelObj.get(k));
            }
        }
        result.put(verName, chRelease);

        Iterator<String> origKeys = original.keys();
        while (origKeys.hasNext()) {
            String key = origKeys.next();
            if (!KEY_PACKAGE.equals(key) && !verName.equals(key)) {
                result.put(key, original.get(key));
            }
        }
        return result;
    }

    private static JSONObject clampAllVersionsTo(JSONObject jo, int maxVersionCode) throws JSONException {
        JSONObject result = new JSONObject();
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (KEY_PACKAGE.equals(key)) {
                result.put(key, jo.get(key));
                continue;
            }
            JSONObject entry = jo.optJSONObject(key);
            if (entry != null) {
                JSONObject copy = copyObject(entry);
                int vc = copy.optInt(KEY_VERSION_CODE, maxVersionCode);
                if (vc > maxVersionCode) {
                    copy.put(KEY_VERSION_CODE, maxVersionCode);
                }
                result.put(key, copy);
            } else {
                result.put(key, jo.get(key));
            }
        }
        return result;
    }

    private static boolean hasAnyFlaggedRelease(JSONObject jo, String flagKey) {
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (KEY_PACKAGE.equals(key)) {
                continue;
            }
            JSONObject entry = jo.optJSONObject(key);
            if (entry != null && entry.optBoolean(flagKey, false)) {
                return true;
            }
        }
        return false;
    }

    private static JSONObject filterOutFlaggedReleases(JSONObject jo, String flagKey, int currentAppVersion)
            throws JSONException {
        JSONObject result = new JSONObject();
        result.put(KEY_PACKAGE, jo.get(KEY_PACKAGE));
        int kept = 0;
        Iterator<String> keys = jo.keys();
        while (keys.hasNext()) {
            String key = keys.next();
            if (KEY_PACKAGE.equals(key)) {
                continue;
            }
            JSONObject entry = jo.optJSONObject(key);
            if (entry != null && entry.optBoolean(flagKey, false)) {
                continue;
            }
            result.put(key, jo.get(key));
            kept++;
        }
        if (kept == 0) {
            return clampAllVersionsTo(jo, currentAppVersion);
        }
        return result;
    }

    private static JSONObject copyObject(JSONObject src) throws JSONException {
        JSONObject copy = new JSONObject();
        Iterator<String> keys = src.keys();
        while (keys.hasNext()) {
            String k = keys.next();
            copy.put(k, src.get(k));
        }
        return copy;
    }
}
