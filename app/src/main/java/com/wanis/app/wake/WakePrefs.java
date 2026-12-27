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
    private static final String KEY_DECLINED_AT = "declined_at";
    private static final String KEY_DECLINED_TWICE = "declined_twice";

    private final SharedPreferences prefs;

    public WakePrefs(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean enabled() {
        return prefs.getBoolean(KEY_ENABLED, false);
    }

    /** When he said no, or 0 when he never has. */
    public long declinedAt() {
        return prefs.getLong(KEY_DECLINED_AT, 0L);
    }

    public void setDeclinedAt(long millis) {
        prefs.edit().putLong(KEY_DECLINED_AT, millis).apply();
    }

    /** A second no is final; the question does not come back after that. */
    public boolean declinedTwice() {
        return prefs.getBoolean(KEY_DECLINED_TWICE, false);
    }

    public void setDeclinedTwice(boolean twice) {
        prefs.edit().putBoolean(KEY_DECLINED_TWICE, twice).apply();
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
