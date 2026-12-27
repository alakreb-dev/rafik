package com.wanis.app.schedule;

import android.app.AlarmManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;

import com.wanis.app.alarm.AlarmMath;
import com.wanis.app.alarm.AlarmReceiver;

/**
 * Registers our own alarms with the operating system.
 *
 * `setAlarmClock` is used on purpose: it is exact, it survives doze, it shows the
 * system's own alarm icon, and it keeps the alarm even if this process dies. The
 * pending intent goes to our receiver, which rings through our own screen - no
 * clock app, no intent into somebody else's UI, nothing that MIUI's alarm
 * handling can quietly change.
 */
public final class AlarmScheduler {

    public enum Result { SCHEDULED, NEEDS_EXACT_ALARM_PERMISSION, FAILED }

    private final Context context;
    private final AlarmManager alarms;

    public AlarmScheduler(Context context) {
        this.context = context.getApplicationContext();
        this.alarms = (AlarmManager) this.context.getSystemService(Context.ALARM_SERVICE);
    }

    public boolean canScheduleExact() {
        if (alarms == null) return false;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return alarms.canScheduleExactAlarms();
        return true;
    }

    public Result schedule(AlarmStore.Alarm alarm) {
        if (alarms == null) return Result.FAILED;
        if (!canScheduleExact()) return Result.NEEDS_EXACT_ALARM_PERMISSION;
        try {
            PendingIntent fire = fireIntent(alarm.id);
            alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(alarm.at, fire), fire);
            return Result.SCHEDULED;
        } catch (SecurityException e) {
            return Result.NEEDS_EXACT_ALARM_PERMISSION;
        } catch (RuntimeException e) {
            return Result.FAILED;
        }
    }

    /** After a reboot or a permission grant: put every stored alarm back. */
    public int rescheduleAll() {
        if (!canScheduleExact()) return 0;
        int count = 0;
        long now = System.currentTimeMillis();
        AlarmStore store = new AlarmStore(context);
        for (AlarmStore.Alarm a : store.all()) {
            if (a.at <= now) {
                // Missed while the phone was off. A daily alarm moves to its next
                // time; a one-shot is dropped rather than ringing hours late.
                if (a.daily) {
                    long next = AlarmMath.nextOccurrence(a.hour, a.minute, now);
                    store.remove(a.id);
                    AlarmStore.Alarm fresh = store.add(next, a.hour, a.minute, true, a.kind, a.label);
                    if (schedule(fresh) == Result.SCHEDULED) count++;
                } else {
                    store.remove(a.id);
                }
                continue;
            }
            if (schedule(a) == Result.SCHEDULED) count++;
        }
        return count;
    }

    public void cancel(String id) {
        if (alarms != null) alarms.cancel(fireIntent(id));
        new AlarmStore(context).remove(id);
    }

    private PendingIntent fireIntent(String id) {
        Intent intent = new Intent(context, AlarmReceiver.class).setAction(AlarmReceiver.ACTION_RING);
        intent.putExtra(AlarmReceiver.EXTRA_ID, id);
        intent.setData(Uri.parse("nour://alarm/" + id));
        return PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
