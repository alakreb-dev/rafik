package com.wanis.app.schedule;

import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/** A reboot clears every alarm. This puts them back. */
public class BootReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        String action = intent.getAction();
        if (Intent.ACTION_BOOT_COMPLETED.equals(action)
                || Intent.ACTION_MY_PACKAGE_REPLACED.equals(action)
                || "android.intent.action.QUICKBOOT_POWERON".equals(action)) {
            ReminderScheduler scheduler = new ReminderScheduler(context);
            scheduler.ensureChannel();
            scheduler.rescheduleAll();
            // Queued actions ("ابعت رسالة الساعة 7") are alarms too, and a reboot
            // clears them the same way.
            QueuedActionReceiver.rescheduleAll(context);
            new AlarmScheduler(context).rescheduleAll();
        }
    }
}
