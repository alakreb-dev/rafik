package com.wanis.app;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.IBinder;

import com.wanis.app.schedule.ReminderScheduler;

/**
 * Keeps the microphone open while the app runs, so the face hears him without a
 * button. The notification is mandatory and cannot be hidden - that is the
 * honest price of a microphone that stays on - and it carries a stop action.
 *
 * Android 14+ requires the microphone foreground-service type declared in the
 * manifest; without it this service crashes on start.
 */
public class ListeningService extends Service {

    public static final String ACTION_START = "com.wanis.app.LISTEN_START";
    public static final String ACTION_STOP = "com.wanis.app.LISTEN_STOP";
    private static final int NOTIFICATION_ID = 41;

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        if (intent != null && ACTION_STOP.equals(intent.getAction())) {
            stopForeground(STOP_FOREGROUND_REMOVE);   // API 24+, and minSdk is 26
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundCompat();
        return START_STICKY;
    }

    private void startForegroundCompat() {
        new ReminderScheduler(this).ensureChannel();

        Intent open = new Intent();
        open.setClassName(this, "com.wanis.app.MainActivity");
        PendingIntent openPending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, ListeningService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Notification notification = new Notification.Builder(this, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle("نور بتسمعك")
                .setContentText("المايك مفتوح طول ما هو شغال — دوس تقفله")
                .setOngoing(true)
                .setContentIntent(openPending)
                .addAction(new Notification.Action.Builder(null, "وقف", stopPending).build())
                .build();

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, notification);
        }
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
