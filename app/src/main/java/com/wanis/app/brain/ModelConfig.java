package com.wanis.app.brain;

import android.content.Context;
import android.content.SharedPreferences;

import com.wanis.app.BuildConfig;

/**
 * Where his server lives, and the key that opens it.
 *
 * Neither is in the build and neither is in this file: both arrive at runtime,
 * typed on the phone or pushed once with
 * `adb shell am start ... --es modelUrl ... --es modelKey ...`, and are removed
 * from the intent the moment they are stored. The key is never logged and never
 * shown again - the settings screen can only say whether one is set.
 */
public final class ModelConfig {

    private static final String FILE = "nour-model";
    private static final String KEY_URL = "url";
    private static final String KEY_KEY = "key";
    private static final String KEY_MODEL = "model";
    /**
     * His deployment. It is a default, not a secret: the key is what has to
     * arrive at runtime. A different endpoint can still be pushed the same way.
     */
    public static final String DEFAULT_URL = "https://alakreb-ai-api.vercel.app/v1/chat/completions";

    private final SharedPreferences prefs;

    public ModelConfig(Context context) {
        this.prefs = context.getApplicationContext()
                .getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public String url() {
        return prefs.getString(KEY_URL, DEFAULT_URL);
    }

    public void setUrl(String url) {
        prefs.edit().putString(KEY_URL, url == null ? "" : url.trim()).apply();
    }

    /**
     * The runtime key wins; a private build may carry one as its default, which
     * is how the key reaches his phone without him ever touching a computer.
     * A public build has this empty and stays key-free.
     */
    public String key() {
        String runtime = prefs.getString(KEY_KEY, "");
        if (!runtime.isEmpty()) return runtime;
        try {
            return BuildConfig.MODEL_API_KEY == null ? "" : BuildConfig.MODEL_API_KEY;
        } catch (Throwable absent) {
            return "";                       // a build without the field is still a build
        }
    }

    /** Where the key came from, for a log line that never prints the key itself. */
    public String keySource() {
        if (!prefs.getString(KEY_KEY, "").isEmpty()) return "runtime";
        try {
            return BuildConfig.MODEL_API_KEY == null || BuildConfig.MODEL_API_KEY.isEmpty()
                    ? "none" : "build";
        } catch (Throwable absent) {
            return "none";
        }
    }

    public void setKey(String key) {
        prefs.edit().putString(KEY_KEY, key == null ? "" : key.trim()).apply();
    }

    public String model() {
        return prefs.getString(KEY_MODEL, ModelDefaults.MODEL);
    }

    public void setModel(String model) {
        prefs.edit().putString(KEY_MODEL, model == null || model.trim().isEmpty()
                ? ModelDefaults.MODEL : model.trim()).apply();
    }

    public boolean hasKey() {
        return !key().isEmpty();
    }

    public boolean configured() {
        return url().startsWith("http") && hasKey();
    }

    /** What the settings screen may say out loud: never the key itself. */
    public String describe() {
        if (!configured()) return "السيرفر مش متظبط، فهي بترد من اللي عندها.";
        return "السيرفر متظبط: " + model();
    }
}
