package com.wanis.app.actions;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reading Egyptian Arabic out of what the recogniser returned.
 *
 * No Android types: this is the part that can be wrong in a way that matters -
 * an alarm at the wrong hour, a message at the wrong time - so it is kept pure
 * and checked on a desktop JVM with a table of real phrases
 * (tools/actions-check). The recogniser hands back text without diacritics and
 * with the hamza forms already folded by RulesBrain.normalize, which is why the
 * patterns here are written in that normalised form: "الساعه", not "الساعة".
 */
final class Phrase {

    private static final Pattern CLOCK = Pattern.compile("الساعه\\s*(\\d{1,2})(?::(\\d{2}))?");
    private static final Pattern CLOCK_ALT = Pattern.compile(
            "(\\d{1,2})(?::(\\d{2}))?\\s*(?:الصبح|بالليل|بعد الضهر|العصر|المغرب|بالعشا)");
    private static final Pattern DURATION = Pattern.compile(
            "(\\d{1,3})\\s*(دقيق|دقايق|دقيقه|ثانيه|ثواني|ساعه|ساعات)");
    private static final Pattern DIGITS = Pattern.compile("(\\d{6,15})");

    private Phrase() { }

    static boolean has(String t, String... needles) {
        for (String n : needles) if (t.contains(n)) return true;
        return false;
    }

    /** The text after the first matching prefix, or null. */
    static String after(String t, String... prefixes) {
        for (String p : prefixes) {
            int i = t.indexOf(p);
            if (i >= 0) {
                String rest = t.substring(i + p.length()).trim();
                rest = rest.replaceAll("^(تطبيق|برنامج)\\s+", "");
                if (!rest.isEmpty()) return rest;
            }
        }
        return null;
    }

    static String digits(String t) {
        Matcher m = DIGITS.matcher(t.replace(" ", ""));
        return m.find() ? m.group(1) : null;
    }

    /** {hour24, minute} or null. */
    static int[] clock(String t) {
        Matcher m = CLOCK.matcher(t);
        if (!m.find()) {
            m = CLOCK_ALT.matcher(t);
            if (!m.find()) return null;
        }
        int hour = Integer.parseInt(m.group(1));
        int minute = m.group(2) == null ? 0 : Integer.parseInt(m.group(2));
        String tail = t.substring(Math.min(t.length(), m.end()));
        if (tail.contains("الا ربع")) minute -= 15;
        else if (tail.contains("و ربع") || tail.contains("وربع")) minute += 15;
        else if (tail.contains("و نص") || tail.contains("ونص")) minute += 30;

        boolean night = t.contains("بالليل") || t.contains("بالعشا");
        boolean afternoon = t.contains("بعد الضهر") || t.contains("العصر") || t.contains("المغرب");
        boolean morning = t.contains("الصبح") || t.contains("الفجر");
        if (night) hour = hour == 12 ? 0 : (hour < 12 ? hour + 12 : hour);
        if (afternoon && hour < 12) hour += 12;
        if (morning && hour == 12) hour = 0;
        if (minute < 0) { minute += 60; hour = (hour + 23) % 24; }
        if (minute > 59) { minute -= 60; hour = (hour + 1) % 24; }
        if (hour > 23) hour %= 24;
        return new int[]{hour, minute};
    }

    /** Seconds for a duration, or 0. */
    static int seconds(String t) {
        Matcher m = DURATION.matcher(t);
        if (!m.find()) return 0;
        int n = Integer.parseInt(m.group(1));
        String unit = m.group(2);
        if (unit.startsWith("ث")) return n;
        if (unit.startsWith("ساع")) return n * 3600;
        return n * 60;
    }

    /** A percentage between 1 and 100, or 0. */
    static int percent(String t) {
        Matcher m = Pattern.compile("(\\d{1,3})").matcher(t);
        return m.find() ? Math.min(100, Integer.parseInt(m.group(1))) : 0;
    }
}
