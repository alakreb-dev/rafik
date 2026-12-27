package com.wanis.app.schedule;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Alarms and timers the app owns.
 *
 * Owned, not delegated: a row here is what makes "ظبطت منبه ٧ الصبح" a true
 * sentence, what survives a reboot, and what she can read back when he asks what
 * is set. A handful of entries, so preferences are enough and there is no schema
 * to migrate.
 */
public final class AlarmStore {

    public static final String KIND_ALARM = "alarm";
    public static final String KIND_TIMER = "timer";

    public static final class Alarm {
        public final String id;
        public final long at;
        public final int hour;
        public final int minute;
        public final boolean daily;
        public final String kind;
        public final String label;

        Alarm(String id, long at, int hour, int minute, boolean daily, String kind, String label) {
            this.id = id;
            this.at = at;
            this.hour = hour;
            this.minute = minute;
            this.daily = daily;
            this.kind = kind;
            this.label = label;
        }
    }

    private static final String PREFS = "nour_alarms";
    private static final String SEP = "\u0001";

    private final Context context;

    public AlarmStore(Context context) {
        this.context = context.getApplicationContext();
    }

    private SharedPreferences prefs() {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public Alarm add(long at, int hour, int minute, boolean daily, String kind, String label) {
        String id = "a" + at + (kind == null ? "" : kind.hashCode());
        prefs().edit().putString(id, at + SEP + hour + SEP + minute + SEP + (daily ? 1 : 0)
                + SEP + kind + SEP + (label == null ? "" : label)).apply();
        return new Alarm(id, at, hour, minute, daily, kind, label);
    }

    public void remove(String id) {
        prefs().edit().remove(id).apply();
    }

    public void clear() {
        prefs().edit().clear().apply();
    }

    public List<Alarm> all() {
        List<Alarm> out = new ArrayList<>();
        for (Map.Entry<String, ?> e : prefs().getAll().entrySet()) {
            Alarm a = parse(e.getKey(), String.valueOf(e.getValue()));
            if (a != null) out.add(a);
        }
        out.sort((x, y) -> Long.compare(x.at, y.at));
        return out;
    }

    private Alarm parse(String id, String raw) {
        String[] p = raw.split(SEP, -1);
        if (p.length < 6) return null;
        try {
            return new Alarm(id, Long.parseLong(p[0]), Integer.parseInt(p[1]),
                    Integer.parseInt(p[2]), "1".equals(p[3]), p[4], p[5]);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
