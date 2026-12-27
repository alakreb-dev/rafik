package com.nexus.companion.schedule;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.nexus.companion.R;

/**
 * Fires when the system delivers a reminder: app closed, phone in his pocket,
 * screen off. Marks the row fired first so a second delivery cannot ring twice.
 */
public class ReminderReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.nexus.companion.REMINDER_FIRE";
    public static final String EXTRA_ID = "reminder_id";
    public static final String EXTRA_TEXT = "reminder_text";

    @Override
    public void onReceive(Context context, Intent intent) {
        String id = intent.getStringExtra(EXTRA_ID);
        if (id == null) return;

        ReminderStore store = new ReminderStore(context);
        ReminderStore.Reminder reminder = store.get(id);
        if (reminder == null || !"pending".equals(reminder.status)) return;
        store.markFired(id);

        ReminderScheduler scheduler = new ReminderScheduler(context);
        scheduler.ensureChannel();

        Intent open = new Intent();
        open.setClassName(context, "com.nexus.companion.MainActivity");
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        open.putExtra(EXTRA_ID, id);
        PendingIntent openPending = PendingIntent.getActivity(context, id.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("فاكرك")
                .setContentText(reminder.text)
                .setStyle(new Notification.BigTextStyle()
                        .bigText(reminder.text + "\n" + reminder.resolved))
                .setCategory(Notification.CATEGORY_REMINDER)
                .setAutoCancel(true)
                .setContentIntent(openPending)
                .build();

        NotificationManager manager =
                (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        manager.notify(id.hashCode(), notification);
    }
}
