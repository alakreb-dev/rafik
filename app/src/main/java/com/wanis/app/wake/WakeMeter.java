package com.wanis.app.wake;

import android.content.Context;
import android.os.BatteryManager;

/**
 * The battery cost of listening, as a number rather than an adjective.
 *
 * He is going to ask what always-on listening costs him, and "خفيف" is not an
 * answer. This samples the process's own CPU time and the battery level while the
 * detector runs and turns them into two numbers: CPU seconds per hour, and
 * battery percentage points per hour. Both go to logcat and to the settings
 * screen; the plan is to report the measured value, not an estimate.
 *
 * It measures this app, not the phone: if MIUI is killing and restarting the
 * service, the number will show that too, as an implausibly low CPU time.
 */
public final class WakeMeter {

    private final Context context;
    private long startedAtMs;
    private long startedCpuMs;
    private int startedLevel;
    private boolean running;

    public WakeMeter(Context context) {
        this.context = context.getApplicationContext();
    }

    public void start() {
        startedAtMs = System.currentTimeMillis();
        startedCpuMs = android.os.Process.getElapsedCpuTime();
        startedLevel = level();
        running = true;
    }

    /** {minutes, cpuSeconds, batteryPoints, levelNow}. */
    public double[] sample() {
        if (!running) return new double[]{0, 0, 0, level()};
        double minutes = (System.currentTimeMillis() - startedAtMs) / 60000.0;
        double cpuSeconds = (android.os.Process.getElapsedCpuTime() - startedCpuMs) / 1000.0;
        double points = startedLevel - level();
        return new double[]{minutes, cpuSeconds, points, level()};
    }

    /** One line, the way it should be reported: per hour, not per session. */
    public String report() {
        double[] s = sample();
        if (s[0] < 1) return "لسه مش قاس حاجة";
        double cpuPerHour = s[1] * 60.0 / s[0];
        double pointsPerHour = s[2] * 60.0 / s[0];
        return String.format(java.util.Locale.US,
                "%.0f ثانية معالج في الساعة، %.2f%% بطارية في الساعة (بعد %.0f دقيقة)",
                cpuPerHour, pointsPerHour, s[0]);
    }

    private int level() {
        BatteryManager battery =
                (BatteryManager) context.getSystemService(Context.BATTERY_SERVICE);
        return battery == null ? -1 : battery.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY);
    }
}
