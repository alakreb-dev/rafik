package com.wanis.app.schedule;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import com.wanis.app.R;
import android.net.Uri;
import android.util.Log;

import java.util.Map;

/**
 * "اعمل كذا الساعة كذا" - an action held until a time, not a reminder to do it
 * himself.
 *
 * The action is stored in preferences (a handful of entries, no schema to
 * migrate) and registered with the alarm clock, the same way reminders are, so
 * it survives the app being killed and the phone being rebooted.
 *
 * When it fires, Android 10+ will not let a background receiver open a screen,
 * so the action becomes a notification he taps. That is deliberate: silently
 * launching WhatsApp over whatever he is doing would be worse, and sending a
 * message without him pressing send is not ours to do.
 */
public class QueuedActionReceiver extends BroadcastReceiver {

    public static final String ACTION_FIRE = "com.wanis.app.QUEUED_FIRE";
    public static final String KIND_SMS = "sms";
    public static final String KIND_OPEN_APP = "open_app";

    private static final String PREFS = "queued_actions";
    private static final int NOTIFICATION_ID = 77;

    @Override
    public void onReceive(Context context, Intent intent) {
        if (intent == null || !ACTION_FIRE.equals(intent.getAction())) return;
        String id = intent.getStringExtra("id");
        if (id == null) return;
        String[] parts = load(context, id);
        remove(context, id);
        if (parts == null) return;
        post(context, parts[0], parts[1], parts[2]);
    }

    /** Stores and schedules. False when the exact-alarm permission is missing. */
    public static boolean schedule(Context context, long at, String kind, String target, String body) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return false;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                && !alarms.canScheduleExactAlarms()) {
            return false;
        }
        String id = "q" + at + kind.hashCode();
        save(context, id, kind, target, body, at);
        try {
            PendingIntent fire = fireIntent(context, id);
            alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(at, fire), fire);
            return true;
        } catch (SecurityException e) {
            return false;
        }
    }

    /** After a reboot, or when the exact-alarm permission comes back. */
    public static void rescheduleAll(Context context) {
        AlarmManager alarms = (AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
        if (alarms == null) return;
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.S
                && !alarms.canScheduleExactAlarms()) return;
        Map<String, ?> all = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getAll();
        long now = System.currentTimeMillis();
        for (String id : all.keySet()) {
            String[] parts = load(context, id);
            if (parts == null) continue;
            long at = Long.parseLong(parts[3]);
            if (at <= now) { remove(context, id); continue; }
            try {
                PendingIntent fire = fireIntent(context, id);
                alarms.setAlarmClock(new AlarmManager.AlarmClockInfo(at, fire), fire);
            } catch (RuntimeException e) {
                Log.w("Nour", "could not re-arm queued action " + id);
            }
        }
    }

    private static PendingIntent fireIntent(Context context, String id) {
        Intent intent = new Intent(context, QueuedActionReceiver.class).setAction(ACTION_FIRE);
        intent.putExtra("id", id);
        intent.setData(Uri.parse("nour://queued/" + id));
        return PendingIntent.getBroadcast(context, id.hashCode(), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }

    private static void post(Context context, String kind, String target, String body) {
        Intent open;
        String title;
        if (KIND_SMS.equals(kind)) {
            open = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + target));
            if (body != null) open.putExtra("sms_body", body);
            title = "الرسالة جاهزة";
        } else {
            open = context.getPackageManager().getLaunchIntentForPackage(target);
            title = "التطبيق جاهز";
        }
        if (open == null) return;
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);

        PendingIntent content = PendingIntent.getActivity(context, target.hashCode(), open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        new ReminderScheduler(context).ensureChannel();
        Notification notification = new Notification.Builder(context, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(title)
                .setContentText("دوس عشان أكمّل")
                .setAutoCancel(true)
                .setContentIntent(content)
                .build();
        android.app.NotificationManager manager =
                (android.app.NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (manager != null) manager.notify(NOTIFICATION_ID, notification);
    }

    private static void save(Context context, String id, String kind, String target,
                             String body, long at) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putString(id, kind + "\u0001" + target + "\u0001" + (body == null ? "" : body)
                        + "\u0001" + at)
                .apply();
    }

    private static String[] load(Context context, String id) {
        String raw = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(id, null);
        if (raw == null) return null;
        String[] parts = raw.split("\u0001", -1);
        return parts.length >= 4 ? parts : null;
    }

    private static void remove(Context context, String id) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(id).apply();
    }

    /** How many actions are waiting; the face uses this to say so. */
    public static int pending(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getAll().size();
    }
}
