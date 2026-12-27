package com.wanis.app.schedule;

import android.app.AlarmManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;

/**
 * The system sends this when the user grants exact-alarm access. Revoking it
 * cancels every pending alarm, so re-registering here is not optional.
 */
public class ExactAlarmPermissionReceiver extends BroadcastReceiver {
    @Override
    public void onReceive(Context context, Intent intent) {
        if (AlarmManager.ACTION_SCHEDULE_EXACT_ALARM_PERMISSION_STATE_CHANGED
                .equals(intent.getAction())) {
            new ReminderScheduler(context).rescheduleAll();
            QueuedActionReceiver.rescheduleAll(context);
            new AlarmScheduler(context).rescheduleAll();
        }
    }
}
