package com.wanis.app.alarm;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.wanis.app.R;
import android.net.Uri;
import android.os.Build;

import com.wanis.app.schedule.AlarmScheduler;
import com.wanis.app.schedule.AlarmStore;
import com.wanis.app.schedule.ReminderScheduler;

/**
 * The moment an alarm fires.
 *
 * Two things happen, in this order, because either one alone can fail: the alarm
 * is re-armed first (a daily alarm must survive this process being killed a
 * second later), and then the ring screen is brought up through a full-screen
 * intent, which is the only way Android lets an app take the screen from the
 * background and over the lock screen.
 */
public class AlarmReceiver extends BroadcastReceiver {

    public static final String ACTION_RING = "com.wanis.app.ALARM_RING";
    public static final String ACTION_DISMISS = "com.wanis.app.ALARM_DISMISS";
    public static final String EXTRA_ID = "id";
    public static final String CHANNEL_ALARMS = "nour.alarms";
    private static final int NOTIFICATION_ID = 91;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null) return;
        String id = intent.getStringExtra(EXTRA_ID);

        if (ACTION_DISMISS.equals(intent.getAction())) {
            NotificationManager manager =
                    (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
            if (manager != null) manager.cancel(NOTIFICATION_ID);
            return;
        }
        if (!ACTION_RING.equals(intent.getAction())) return;

        AlarmStore store = new AlarmStore(context);
        AlarmStore.Alarm alarm = null;
        for (AlarmStore.Alarm a : store.all()) {
            if (a.id.equals(id)) { alarm = a; break; }
        }

        // Re-arm before anything else: a daily alarm must not depend on what
        // happens next.
        if (alarm != null) {
            if (alarm.daily) {
                long next = AlarmMath.nextOccurrence(alarm.hour, alarm.minute,
                        System.currentTimeMillis() + 60000L);
                store.remove(alarm.id);
                AlarmStore.Alarm fresh = store.add(next, alarm.hour, alarm.minute, true,
                        alarm.kind, alarm.label);
                new AlarmScheduler(context).schedule(fresh);
            } else {
                store.remove(alarm.id);
            }
        }

        ensureChannel(context);
        Intent ring = new Intent(context, AlarmActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(EXTRA_ID, id);
        ring.setData(Uri.parse("nour://ring/" + (id == null ? "x" : id)));
        PendingIntent full = PendingIntent.getActivity(context,
                id == null ? 0 : id.hashCode(), ring,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        String title = alarm != null && AlarmStore.KIND_TIMER.equals(alarm.kind) ? "الوقت خلص" : "المنبه";
        String text = alarm != null && alarm.label != null && !alarm.label.isEmpty()
                ? alarm.label : "دوس عشان تقفله";

        Intent dismiss = new Intent(context, AlarmReceiver.class)
                .setAction(ACTION_DISMISS)
                .putExtra(EXTRA_ID, id)
                .setData(Uri.parse("nour://dismiss/" + (id == null ? "x" : id)));
        PendingIntent dismissPending = PendingIntent.getBroadcast(context,
                (id == null ? 1 : id.hashCode() + 1), dismiss,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(context, CHANNEL_ALARMS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText(text)
                .setCategory(Notification.CATEGORY_ALARM)
                .setOngoing(true)
                .setAutoCancel(false)
                .setFullScreenIntent(full, true)
                .setContentIntent(full)
                .addAction(new Notification.Action.Builder(null, "وقف", dismissPending).build())
                .build();

        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, notification);

        // The full-screen intent covers the locked case; a direct start covers the
        // unlocked one, where some builds ignore it.
        try {
            context.startActivity(ring);
        } catch (RuntimeException e) {
            android.util.Log.w("Nour", "alarm screen start refused: " + e.getMessage());
        }
    }

    private void ensureChannel(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager == null) return;
        android.app.NotificationChannel channel = new android.app.NotificationChannel(
                CHANNEL_ALARMS, "المنبه", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("المنبه والمؤقت بتاع نور");
        channel.enableVibration(true);
        manager.createNotificationChannel(channel);
    }
}
