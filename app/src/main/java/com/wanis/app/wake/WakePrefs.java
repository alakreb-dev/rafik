package com.wanis.app.wake;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * The wake word's two settings, and nothing else: whether she is listening, and
 * how eagerly. His voice lives in {@link WakeEnrollment}, not here.
 *
 * There is no account, no key and no service behind the wake word: the only
 * thing that can recognise him is the phone that heard him record it.
 */
public final class WakePrefs {

    private static final String FILE = "nour-wake";
    private static final String KEY_ENABLED = "enabled";
    private static final String KEY_SENSITIVITY = "sensitivity";
    private static final String KEY_ASKED = "asked";

    private final SharedPreferences prefs;

    public WakePrefs(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    /** The first-launch question is asked once. A "no" is an answer, not a retry. */
    public boolean askedOnce() {
        return prefs.getBoolean(KEY_ASKED, false);
    }

    public void setAskedOnce(boolean asked) {
        prefs.edit().putBoolean(KEY_ASKED, asked).apply();
    }

    public void setEnabled(boolean enabled) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply();
    }

    /**
     * 0 low, 1 normal, 2 high. Higher catches more of him and more of the
     * television; the failure he cannot tolerate is being ignored, so the default
     * leans towards catching him.
     */
    public int sensitivity() {
        return Math.max(0, Math.min(2, prefs.getInt(KEY_SENSITIVITY, 1)));
    }

    public void setSensitivity(int value) {
        prefs.edit().putInt(KEY_SENSITIVITY, Math.max(0, Math.min(2, value))).apply();
    }

    public int nextSensitivity() {
        int next = (sensitivity() + 1) % 3;
        setSensitivity(next);
        return next;
    }
}
