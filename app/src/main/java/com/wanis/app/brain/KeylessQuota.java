package com.wanis.app.brain;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

/**
 * The free tier's daily allowance, counted rather than discovered.
 *
 * A keyless endpoint gives a hundred replies a day per network and resets at
 * midnight UTC. That is enough for one person to talk to her all day - if she
 * stops spending them on things the rules can answer, which is what the router
 * does - and it is not enough to be careless with.
 *
 * So the count is kept on the phone: when the tier answers "no more today" she
 * stops trying until the reset, answers from the rules in her own voice, and
 * never mentions quotas. The number is readable, so "why is she answering
 * simply?" has an answer that is a number.
 *
 * Pure Java with a tiny store interface, so the arithmetic is tested on a
 * desktop before a phone sees it.
 */
public final class KeylessQuota {

    public interface Store {
        String get(String key, String fallback);

        void put(String key, String value);
    }

    /** What the endpoint allows per network per day, as it reported it. */
    public static final int DAILY_LIMIT = 100;

    private static final String KEY_DAY = "quotaDay";
    private static final String KEY_USED = "quotaUsed";
    private static final String KEY_SPENT = "quotaSpent";

    private final Store store;
    private final long nowMs;

    public KeylessQuota(Store store) {
        this(store, System.currentTimeMillis());
    }

    KeylessQuota(Store store, long nowMs) {
        this.store = store;
        this.nowMs = nowMs;
    }

    /** The UTC day, because that is when the endpoint resets. */
    public String day() {
        SimpleDateFormat format = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        format.setTimeZone(TimeZone.getTimeZone("UTC"));
        return format.format(new Date(nowMs));
    }

    public int used() {
        if (!day().equals(store.get(KEY_DAY, ""))) return 0;   // a new day starts empty
        try {
            return Integer.parseInt(store.get(KEY_USED, "0"));
        } catch (NumberFormatException broken) {
            return 0;
        }
    }

    public int remaining() {
        return Math.max(0, DAILY_LIMIT - used());
    }

    /** True when there is no point trying today: either the count or the endpoint said so. */
    public boolean spent() {
        if (!day().equals(store.get(KEY_DAY, ""))) return false;
        if ("1".equals(store.get(KEY_SPENT, "0"))) return true;
        return used() >= DAILY_LIMIT;
    }

    public void recordUse() {
        rollOver();
        store.put(KEY_USED, String.valueOf(used() + 1));
    }

    /** The endpoint refused for quota reasons: do not spend another attempt today. */
    public void recordExhausted() {
        rollOver();
        store.put(KEY_SPENT, "1");
    }

    /** One line, with the number in it. Safe to say out loud. */
    public String describe() {
        if (spent()) {
            return "الحد المجاني خلص النهاردة (" + used() + " من " + DAILY_LIMIT
                    + "). هرد من اللي عندي لحد بكرة.";
        }
        return "استخدمت " + used() + " من " + DAILY_LIMIT + " النهاردة.";
    }

    private void rollOver() {
        String today = day();
        if (!today.equals(store.get(KEY_DAY, ""))) {
            store.put(KEY_DAY, today);
            store.put(KEY_USED, "0");
            store.put(KEY_SPENT, "0");
        }
    }
}
