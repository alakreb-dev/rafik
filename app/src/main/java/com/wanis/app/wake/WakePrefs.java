package com.wanis.app.wake;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The wake word's three settings, and nothing else.
 *
 * The AccessKey is not in this tree and never will be: it is typed once on the
 * phone (or pushed with `adb ... --es wakeKey ...`) and kept in private
 * preferences. An AccessKey compiled into an APK is extractable, and anyone who
 * extracts it spends his quota.
 */
public final class WakePrefs {

    private static final String FILE = "nour-wake";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_ACCESS = "access";
    private static final String KEY_SENSITIVITY = "sensitivity";
    private static final String KEY_PHRASE = "phrase";

    /**
     * The phrase the engine will listen for once one exists. No model file ships
     * yet: res/raw is empty until the engine is chosen, so this name alone wakes
     * nothing. Kept as a name rather than a filename so nothing points at a file
     * that is not in the tree.
     */
    public static final String DEFAULT_PHRASE = "ya_noor";

    private final SharedPreferences prefs;

    public WakePrefs(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    public String accessKey() {
        return prefs.getString(KEY_ACCESS, "");
    }

    /** Stored, never logged, never echoed back to a screen. */
    public void setAccessKey(String key) {
        prefs.edit().putString(KEY_ACCESS, key == null ? "" : key.trim()).apply();
    }

    public boolean hasAccessKey() {
        return accessKey().length() > 0;
    }

    /** 0.5 is the engine's default; higher hears more and mistakes more. */
    public float sensitivity() {
        return prefs.getFloat(KEY_SENSITIVITY, 0.5f);
    }

    public void setSensitivity(float value) {
        prefs.edit().putFloat(KEY_SENSITIVITY, Math.max(0f, Math.min(1f, value))).apply();
    }

    public String phrase() {
        return prefs.getString(KEY_PHRASE, DEFAULT_PHRASE);
    }
}
