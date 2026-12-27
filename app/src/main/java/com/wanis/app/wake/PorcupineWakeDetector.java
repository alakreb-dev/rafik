package com.wanis.app.wake;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.Log;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.lang.reflect.InvocationHandler;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;

/**
 * Porcupine, reached reflectively so the tree builds with no dependency at all.
 *
 * Why reflection: the build machine's Gradle cache may not have
 * `ai.picovoice:porcupine-android`. With this shape the app still compiles and
 * still runs - and when the engine is missing it reports itself unavailable and
 * the microphone stays closed, which is the only safe failure for a wake word.
 * If the build agent confirms the artifact resolves, this becomes a direct
 * import and a dependency line; nothing else changes.
 *
 * The engine listens for one phrase and nothing else. No audio leaves this
 * class: Porcupine consumes frames and returns an index or -1.
 */
public final class PorcupineWakeDetector implements WakeDetector {

    private static final String TAG = "NourWake";
    private static final String MANAGER = "ai.picovoice.porcupine.PorcupineManager";
    private static final String CALLBACK = "ai.picovoice.porcupine.PorcupineManagerCallback";
    private static final String BUILDER = "ai.picovoice.porcupine.PorcupineManager$Builder";
    private static final long DEBOUNCE_MS = 2000;

    private final Context context;
    private final WakePrefs prefs;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final WakeMeter meter;

    private Object manager;
    private boolean running;
    private long lastWakeAt;
    private String unavailable = "";

    public PorcupineWakeDetector(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new WakePrefs(this.context);
        this.meter = new WakeMeter(this.context);
    }

    @Override
    public boolean isAvailable() {
        if (!enginePresent()) {
            unavailable = "محرك كلمة التنبيه مش متثبت في النسخة دي";
            return false;
        }
        if (!prefs.hasAccessKey()) {
            unavailable = "محتاجة مفتاح Picovoice يتكتب مرة واحدة من الإعدادات";
            return false;
        }
        if (phraseFile() == null) {
            unavailable = "ملف كلمة التنبيه مش موجود في التطبيق";
            return false;
        }
        unavailable = "";
        return true;
    }

    @Override
    public void start(final Listener listener) {
        if (running) return;
        if (!isAvailable()) {
            listener.onUnavailable(unavailable);
            return;
        }
        try {
            Class<?> callbackClass = Class.forName(CALLBACK);
            InvocationHandler handler = new InvocationHandler() {
                @Override
                public Object invoke(Object proxy, Method method, Object[] args) {
                    if ("invoke".equals(method.getName())) onDetected(listener);
                    return null;
                }
            };
            Object callback = Proxy.newProxyInstance(
                    callbackClass.getClassLoader(), new Class[]{callbackClass}, handler);

            Class<?> builderClass = Class.forName(BUILDER);
            Object builder = builderClass.getConstructor().newInstance();
            builder = call(builder, builderClass, "setAccessKey", new Class[]{String.class},
                    new Object[]{prefs.accessKey()});
            builder = call(builder, builderClass, "setKeywordPath", new Class[]{String.class},
                    new Object[]{phraseFile().getAbsolutePath()});
            builder = call(builder, builderClass, "setSensitivity", new Class[]{float.class},
                    new Object[]{prefs.sensitivity()});

            Class<?> managerClass = Class.forName(MANAGER);
            Method build = builderClass.getMethod("build", Context.class, callbackClass);
            manager = build.invoke(builder, context, callback);

            // Newer SDKs take the callback at build time and a bare start().
            Method start = managerClass.getMethod("start");
            start.invoke(manager);

            running = true;
            meter.start();
            Log.i(TAG, "wake detector running: " + describe());
        } catch (Throwable t) {
            Throwable cause = unwrap(t);
            unavailable = "كلمة التنبيه مش شغالة: " + shortReason(cause);
            Log.w(TAG, "start failed: " + unavailable, cause);
            deleteManager();
            running = false;
            listener.onUnavailable(unavailable);
        }
    }

    @Override
    public void stop() {
        if (manager == null) {
            running = false;
            return;
        }
        // The microphone is released here, before anything else may take it.
        try {
            Class.forName(MANAGER).getMethod("stop").invoke(manager);
        } catch (Throwable t) {
            Log.w(TAG, "stop failed", unwrap(t));
        }
        if (running) Log.i(TAG, "battery while listening: " + meter.report());
        deleteManager();
        running = false;
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public String describe() {
        if (!enginePresent()) return "Porcupine: مش متثبت";
        if (!prefs.hasAccessKey()) return "Porcupine: مفتاح ناقص";
        return "Porcupine: " + prefs.phrase() + "، حساسية " + prefs.sensitivity();
    }

    /** Battery, as the number he will be given. */
    public String batteryReport() {
        return meter.report();
    }

    // ------------------------------------------------------------- internals

    private void onDetected(final Listener listener) {
        long now = System.currentTimeMillis();
        if (now - lastWakeAt < DEBOUNCE_MS) return;
        lastWakeAt = now;
        main.post(listener::onWakeWord);
    }

    private void deleteManager() {
        if (manager == null) return;
        final Object doomed = manager;
        manager = null;
        try {
            Class.forName(MANAGER).getMethod("delete").invoke(doomed);
        } catch (Throwable t) {
            Log.w(TAG, "delete failed", unwrap(t));
        }
    }

    private boolean enginePresent() {
        try {
            Class.forName(MANAGER);
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /**
     * res/raw cannot be handed to the engine as a path, so the model is copied
     * into private storage once. res/raw, not assets: the app's gate fails the
     * build on any asset, and that gate is not being weakened for a model file.
     */
    private File phraseFile() {
        String name = prefs.phrase();
        int id = context.getResources().getIdentifier(name, "raw", context.getPackageName());
        if (id == 0) return null;
        File dir = new File(context.getFilesDir(), "wake");
        if (!dir.exists() && !dir.mkdirs()) return null;
        File target = new File(dir, name + ".ppn");
        try {
            long known = target.exists() ? target.length() : -1;
            InputStream in = context.getResources().openRawResource(id);
            try {
                if (known == in.available() && known > 0) return target;
            } finally {
                in.close();
            }
            in = context.getResources().openRawResource(id);
            FileOutputStream out = new FileOutputStream(target);
            try {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
            } finally {
                out.close();
                in.close();
            }
            return target;
        } catch (Throwable t) {
            Log.w(TAG, "could not stage the phrase model", t);
            return null;
        }
    }

    private static Object call(Object target, Class<?> type, String name,
                               Class<?>[] args, Object[] values) throws Exception {
        return type.getMethod(name, args).invoke(target, values);
    }

    private static Throwable unwrap(Throwable t) {
        if (t instanceof InvocationTargetException && t.getCause() != null) return t.getCause();
        return t;
    }

    private static String shortReason(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isEmpty()) message = t.getClass().getSimpleName();
        return message.length() > 120 ? message.substring(0, 120) : message;
    }
}
