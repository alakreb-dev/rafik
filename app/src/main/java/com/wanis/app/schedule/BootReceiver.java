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
            // The wake word is the same deal: a reboot takes the microphone away,
            // and it only comes back if he had switched it on.
            if (new com.wanis.app.wake.WakePrefs(context).enabled()) {
                try {
                    android.content.Intent wake = new android.content.Intent(context,
                            com.wanis.app.wake.WakeService.class)
                            .setAction(com.wanis.app.wake.WakeService.ACTION_START);
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
                        context.startForegroundService(wake);
                    } else {
                        context.startService(wake);
                    }
                } catch (Throwable ignored) {
                    // MIUI blocks background starts until Autostart is on; the
                    // switch still works when the app is opened.
                }
            }
        }
    }
}
