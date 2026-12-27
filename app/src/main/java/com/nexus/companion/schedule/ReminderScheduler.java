package com.nexus.companion.schedule;

import android.app.AlarmManager;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * Registers reminders with the operating system, not with a timer in this
 * process. Android kills background apps; an in-process timer fires late or not
 * at all, and that is how assistants fail quietly.
 *
 * Android 12+: SCHEDULE_EXACT_ALARM is a special app access, denied by default
 * for new installs on Android 14+. setExact/setExactAndAllowWhileIdle/
 * setAlarmClock throw SecurityException without it, so canScheduleExactAlarms()
 * is checked before every schedule. Revoking it cancels every pending alarm, so
 * the permission-change receiver re-registers everything. A reboot clears every
 * alarm, so the boot receiver does too.
 */
public class ReminderScheduler {

    public static final String CHANNEL_ID = "rafik.reminders";

    public enum Result { SCHEDULED, NEEDS_EXACT_ALARM_PERMISSION, NEEDS_NOTIFICATIONS, FAILED }

    private final Context context;
    private final AlarmManager alarms;
    private final ReminderStore store;

    public ReminderScheduler(Context context) {
        this.context = context;
        this.alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        this.store = new ReminderStore(context);
    }

    public boolean canScheduleExact() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) return alarms.canScheduleExactAlarms();
        return true;
    }

    public boolean canNotify() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            return context.checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                    == PackageManager.PERMISSION_GRANTED;
        }
        return true;
    }

    public Intent exactAlarmSettingsIntent() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                    Uri.parse("package:" + context.getPackageName()));
        }
        return null;
    }

    public Result schedule(ReminderStore.Reminder reminder) {
        if (!canNotify()) return Result.NEEDS_NOTIFICATIONS;
        if (!canScheduleExact()) return Result.NEEDS_EXACT_ALARM_PERMISSION;
        try {
            AlarmManager.AlarmClockInfo info = new AlarmManager.AlarmClockInfo(
                    reminder.dueAt, showIntent(reminder));
            alarms.setAlarmClock(info, fireIntent(reminder.id, reminder.text));
            return Result.SCHEDULED;
        } catch (SecurityException e) {
            return Result.NEEDS_EXACT_ALARM_PERMISSION;
        } catch (RuntimeException e) {
            return Result.FAILED;
        }
    }

    /** Re-arm everything still pending: on boot, on start, after a permission grant. */
    public int rescheduleAll() {
        if (!canScheduleExact()) return 0;
        int count = 0;
        for (ReminderStore.Reminder r : store.pending()) {
            if (r.dueAt <= System.currentTimeMillis()) continue;
            if (schedule(r) == Result.SCHEDULED) count++;
        }
        return count;
    }

    public void cancel(String id) {
        alarms.cancel(fireIntent(id, ""));
        store.cancel(id);
    }

    private PendingIntent fireIntent(String id, String text) {
        Intent intent = new Intent(context, ReminderReceiver.class);
        intent.setAction(ReminderReceiver.ACTION_FIRE);
        intent.putExtra(ReminderReceiver.EXTRA_ID, id);
        intent.putExtra(ReminderReceiver.EXTRA_TEXT, text);
        intent.setData(Uri.parse("rafik://reminder/" + id));
        return PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private PendingIntent showIntent(ReminderStore.Reminder reminder) {
        Intent intent = new Intent();
        intent.setClassName(context, "com.nexus.companion.MainActivity");
        intent.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        intent.putExtra(ReminderReceiver.EXTRA_ID, reminder.id);
        return PendingIntent.getActivity(context, reminder.id.hashCode() + 1, intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    public void ensureChannel() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        NotificationChannel channel = new NotificationChannel(
                CHANNEL_ID, "التذكيرات", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("التذكيرات اللي انت طلبتها");
        channel.enableVibration(true);
        manager.createNotificationChannel(channel);
    }
}
