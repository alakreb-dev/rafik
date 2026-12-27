package com.wanis.app.alarm;

import java.util.Calendar;

/**
 * The arithmetic behind an alarm, with no Android in it.
 *
 * An alarm that rings at the wrong time is the one failure that cannot be
 * forgiven, so the part that decides *when* is pure and is checked on a desktop
 * JVM against a table of cases (tools/alarm-check), the same way the phrase
 * parser is. The scheduler, the ring and the screen are a thin shell around this.
 */
public final class AlarmMath {

    private AlarmMath() { }

    /** The next time this hour:minute happens, today if it is still ahead. */
    public static long nextOccurrence(int hour, int minute, long now) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(now);
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        if (c.getTimeInMillis() <= now) {
            c.add(Calendar.DAY_OF_YEAR, 1);
        }
        return c.getTimeInMillis();
    }

    /** Tomorrow at the same wall-clock time, for a daily alarm. */
    public static long tomorrow(long at) {
        Calendar c = Calendar.getInstance();
        c.setTimeInMillis(at);
        c.add(Calendar.DAY_OF_YEAR, 1);
        return c.getTimeInMillis();
    }

    /** 7,5 -> "7:05 الصبح" as a person would say it. */
    public static String speak(int hour, int minute) {
        int h12 = hour % 12 == 0 ? 12 : hour % 12;
        String part;
        if (hour < 12) part = "الصبح";
        else if (hour < 17) part = "بعد الضهر";
        else part = "بالليل";
        if (minute == 0) return h12 + " " + part;
        String mm = minute < 10 ? "0" + minute : String.valueOf(minute);
        return h12 + ":" + mm + " " + part;
    }

    /** 600 -> "10 دقايق", 90 -> "دقيقة ونص", 3720 -> "ساعة ودقيقتين". */
    public static String duration(int seconds) {
        if (seconds < 60) return seconds + " ثانية";
        int minutes = seconds / 60;
        int rest = seconds % 60;
        if (minutes < 60) {
            String base = minutes(minutes);
            if (rest == 0) return base;
            return base + " و" + (rest == 30 ? "نص" : rest + " ثانية");
        }
        int hours = minutes / 60;
        int mins = minutes % 60;
        String base = hours(hours);
        if (mins == 0) return base;
        return base + " و" + minutes(mins);
    }

    /** Arabic counts: one, two, three-to-ten, then the singular again. */
    private static String minutes(int n) {
        if (n == 1) return "دقيقة";
        if (n == 2) return "دقيقتين";
        if (n <= 10) return n + " دقايق";
        return n + " دقيقة";
    }

    private static String hours(int n) {
        if (n == 1) return "ساعة";
        if (n == 2) return "ساعتين";
        if (n <= 10) return n + " ساعات";
        return n + " ساعة";
    }
}
