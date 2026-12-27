package com.wanis.app.permissions;

import android.Manifest;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

/**
 * One place that knows which permissions exist, what they are called in Arabic,
 * and how many times he has said no.
 *
 * Two rules from him, and they are the whole design:
 *  - ask for everything once, when the app opens, so he is not interrupted later;
 *  - if he refuses, she says plainly which permission is blocking her and offers
 *    it again - but after the second refusal she stops asking and carries on.
 *
 * A refusal only ever disables the one feature that needed it. Nothing here can
 * stop the app opening, drawing the face or speaking.
 */
public final class Permissions {

    public static final String RECORD_AUDIO = Manifest.permission.RECORD_AUDIO;
    public static final String POST_NOTIFICATIONS = Manifest.permission.POST_NOTIFICATIONS;
    public static final String EXACT_ALARM = "android.permission.SCHEDULE_EXACT_ALARM";
    public static final String WRITE_SETTINGS = Manifest.permission.WRITE_SETTINGS;
    public static final String FULL_SCREEN_INTENT = "android.permission.USE_FULL_SCREEN_INTENT";

    private static final String PREFS = "nour_permissions";
    private static final int MAX_ASKS = 2;

    private Permissions() { }

    /** What he would call it, for a sentence he has to understand. */
    public static String name(String permission) {
        switch (permission) {
            case RECORD_AUDIO: return "المايك";
            case POST_NOTIFICATIONS: return "الإشعارات";
            case EXACT_ALARM: return "المنبهات والتذكيرات";
            case WRITE_SETTINGS: return "تعديل إعدادات الجهاز";
            case FULL_SCREEN_INTENT: return "شاشة المنبه";
            default: return permission;
        }
    }

    /** Why she needs it, in one clause. */
    public static String because(String permission) {
        switch (permission) {
            case RECORD_AUDIO: return "من غيرها مش هسمعك";
            case POST_NOTIFICATIONS: return "من غيرها التذكير هيحصل ومش هتشوفه";
            case EXACT_ALARM: return "من غيرها المنبه ممكن يتأخر أو ميجيش";
            case WRITE_SETTINGS: return "من غيرها مش هقدر أظبط نور الشاشة";
            case FULL_SCREEN_INTENT: return "من غيرها المنبه مش هيطلع فوق الشاشة المقفولة";
            default: return "";
        }
    }

    public static boolean granted(Context context, String permission) {
        if (EXACT_ALARM.equals(permission)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return true;
            android.app.AlarmManager alarms =
                    (android.app.AlarmManager) context.getSystemService(Context.ALARM_SERVICE);
            return alarms != null && alarms.canScheduleExactAlarms();
        }
        if (WRITE_SETTINGS.equals(permission)) return Settings.System.canWrite(context);
        if (FULL_SCREEN_INTENT.equals(permission)) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return true;
            android.app.NotificationManager manager =
                    context.getSystemService(android.app.NotificationManager.class);
            return manager != null && manager.canUseFullScreenIntent();
        }
        return context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED;
    }

    /** A runtime permission is requested in the batch; these need their own screen. */
    public static boolean isRuntime(String permission) {
        return RECORD_AUDIO.equals(permission) || POST_NOTIFICATIONS.equals(permission);
    }

    public static int refusals(Context context, String permission) {
        return prefs(context).getInt(permission, 0);
    }

    public static void noteRefusal(Context context, String permission) {
        prefs(context).edit().putInt(permission, refusals(context, permission) + 1).apply();
    }

    public static void noteGranted(Context context, String permission) {
        prefs(context).edit().putInt(permission, 0).apply();
    }

    /** After two refusals she stops asking: his no is his. */
    public static boolean shouldAsk(Context context, String permission) {
        return !granted(context, permission) && refusals(context, permission) < MAX_ASKS;
    }

    /**
     * Opens the right place for this permission: a runtime request for the mic and
     * the notifications, the system's own screen for the special ones. False when
     * there is nothing to open, so the caller says the sentence and moves on.
     */
    public static boolean open(Activity activity, String permission, int requestCode) {
        if (!shouldAsk(activity, permission)) return false;
        try {
            if (isRuntime(permission)) {
                activity.requestPermissions(new String[]{permission}, requestCode);
                return true;
            }
            Intent intent = settingsIntent(activity, permission);
            if (intent == null) return false;
            activity.startActivity(intent);
            return true;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static Intent settingsIntent(Context context, String permission) {
        switch (permission) {
            case EXACT_ALARM:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    return new Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM,
                            Uri.parse("package:" + context.getPackageName()));
                }
                return null;
            case WRITE_SETTINGS:
                return new Intent(Settings.ACTION_MANAGE_WRITE_SETTINGS,
                        Uri.parse("package:" + context.getPackageName()));
            case FULL_SCREEN_INTENT:
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                    return new Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT,
                            Uri.parse("package:" + context.getPackageName()));
                }
                return null;
            default:
                return new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                        Uri.parse("package:" + context.getPackageName()));
        }
    }

    /** What she says when an action is blocked by a permission he refused. */
    public static String blockedSentence(Context context, String permission) {
        String name = name(permission);
        if (refusals(context, permission) >= MAX_ASKS) {
            return "انت مانعني من إذن " + name + "، فمش هقدر أعملها.";
        }
        return "محتاجة إذن " + name + "، " + because(permission) + ".";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }
}
