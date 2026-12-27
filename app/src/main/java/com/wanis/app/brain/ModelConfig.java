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
    private static final String KEY_ENGINE = "engineUrl";
    private static final String KEY_ENGINE_TOKEN = "engineToken";
    private static final String KEY_FREE = "freeUrl";
    private static final String KEY_FREE_MODEL = "freeModel";
    private static final String KEY_FREE_OFF = "freeOff";
    /**
     * His deployment. It is a default, not a secret: the key is what has to
     * arrive at runtime. A different endpoint can still be pushed the same way.
     */
    public static final String DEFAULT_URL = "https://alakreb-ai-api.vercel.app/v1/chat/completions";

    /**
     * The keyless tier from his own chain: OpenAI shape, no key, a hundred replies
     * a day per network. It is the default because it is what makes her think
     * before the master key exists; the count is kept by {@link KeylessQuota}.
     */
    /**
     * Gemini through its OpenAI-compatible door. First in the chain when the build
     * carries a key, which is the shape his own chain gives it.
     */
    public static final String GEMINI_URL =
            "https://generativelanguage.googleapis.com/v1beta/openai/chat/completions";
    public static final String GEMINI_MODEL = "gemini-3.5-flash-lite";

    public static final String DEFAULT_FREE_URL = "https://text.pollinations.ai/openai";
    public static final String DEFAULT_FREE_MODEL = "openai";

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

    /** His own engine, if he ever gives us one. Empty by default. */
    public String engineUrl() {
        return prefs.getString(KEY_ENGINE, "");
    }

    public String engineToken() {
        return prefs.getString(KEY_ENGINE_TOKEN, "");
    }

    public void setEngineUrl(String url) {
        prefs.edit().putString(KEY_ENGINE, url == null ? "" : url.trim()).apply();
    }

    /**
     * A keyless endpoint, if we have one we are allowed to use. Empty by default:
     * sending his conversations to a host nobody chose for him is not a default.
     */
    public String freeUrl() {
        if (prefs.getBoolean(KEY_FREE_OFF, false)) return "";
        return prefs.getString(KEY_FREE, DEFAULT_FREE_URL);
    }

    /** For switching the keyless tier off without deleting its address. */
    public boolean freeOff() {
        return prefs.getBoolean(KEY_FREE_OFF, false);
    }

    public void setFreeOff(boolean off) {
        prefs.edit().putBoolean(KEY_FREE_OFF, off).apply();
    }

    public void setFreeUrl(String url) {
        prefs.edit().putString(KEY_FREE, url == null ? "" : url.trim()).apply();
    }

    public String freeModel() {
        return prefs.getString(KEY_FREE_MODEL, DEFAULT_FREE_MODEL);
    }

    /** Where the free tier's daily count lives: the same private preferences. */
    public KeylessQuota.Store quotaStore() {
        return new KeylessQuota.Store() {
            @Override
            public String get(String key, String fallback) {
                return prefs.getString(key, fallback);
            }

            @Override
            public void put(String key, String value) {
                prefs.edit().putString(key, value).apply();
            }
        };
    }

    public void setFreeModel(String model) {
        prefs.edit().putString(KEY_FREE_MODEL, model == null ? "" : model.trim()).apply();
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
