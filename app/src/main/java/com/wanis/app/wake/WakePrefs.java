package com.wanis.app.wake;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The wake word's settings, and nothing else.
 *
 * There is no key and no account: the engine that needed one is out, and the
 * detector is written in this tree instead. Nothing here is a secret.
 */
public final class WakePrefs {

    private static final String FILE = "nour-wake";
    private static final String KEY_ENABLED = "enabled";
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
