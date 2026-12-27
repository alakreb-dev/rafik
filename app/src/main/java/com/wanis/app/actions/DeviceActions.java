package com.wanis.app.actions;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.net.Uri;
import android.os.Build;
import android.provider.AlarmClock;
import android.provider.MediaStore;
import android.provider.Settings;
import android.view.KeyEvent;

/**
 * The things نور can actually do to the phone, with no dangerous permission.
 *
 * Every action here is an intent or a public API that Android lets an ordinary
 * app use: opening an app, media keys, the clock app's alarm and timer, the
 * dialer with a number pre-filled, the message composer with a body pre-filled,
 * the wifi and bluetooth panels, the camera, and the volume streams.
 *
 * What it deliberately does not do: send a message by itself, place a call by
 * itself, toggle wifi or bluetooth by itself, or read his contacts. Those need
 * permissions he has not granted, or the accessibility service he has not
 * decided on. Each returns an Arabic sentence when it cannot act, so the app
 * never claims something happened that did not.
 */
public final class DeviceActions {

    private DeviceActions() { }

    /** Opens an app by package. Null when it has no launcher activity. */
    public static String openApp(Activity activity, String pkg) {
        Intent launch = activity.getPackageManager().getLaunchIntentForPackage(pkg);
        if (launch == null) return null;
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(launch);
            return "فتحت " + label(activity, pkg) + ".";
        } catch (ActivityNotFoundException e) {
            return null;
        }
    }

    public static String label(Context context, String pkg) {
        try {
            return context.getPackageManager()
                    .getApplicationLabel(context.getPackageManager().getApplicationInfo(pkg, 0))
                    .toString();
        } catch (Exception e) {
            return pkg;
        }
    }

    public static String media(Activity activity, int keyCode) {
        AudioManager audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return "مفيش تحكم في الصوت على الجهاز.";
        long now = android.os.SystemClock.uptimeMillis();
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, keyCode, 0));
        audio.dispatchMediaKeyEvent(new KeyEvent(now, now, KeyEvent.ACTION_UP, keyCode, 0));
        switch (keyCode) {
            case KeyEvent.KEYCODE_MEDIA_PLAY: return "شغلت.";
            case KeyEvent.KEYCODE_MEDIA_PAUSE: return "وقفت.";
            case KeyEvent.KEYCODE_MEDIA_NEXT: return "اللي بعده.";
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS: return "اللي فات.";
            default: return "تمام.";
        }
    }

    /** direction: +1 louder, -1 quieter, 0 mute. */
    public static String volume(Activity activity, int direction) {
        AudioManager audio = (AudioManager) activity.getSystemService(Context.AUDIO_SERVICE);
        if (audio == null) return "مفيش تحكم في الصوت على الجهاز.";
        if (direction == 0) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_MUTE,
                    AudioManager.FLAG_SHOW_UI);
            return "كتمت الصوت.";
        }
        int step = direction > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER;
        for (int i = 0; i < 3; i++) {
            audio.adjustStreamVolume(AudioManager.STREAM_MUSIC, step, AudioManager.FLAG_SHOW_UI);
        }
        return direction > 0 ? "عليت الصوت." : "وطيت الصوت.";
    }

    public static String alarm(Activity activity, int hour, int minute) {
        Intent intent = new Intent(AlarmClock.ACTION_SET_ALARM)
                .putExtra(AlarmClock.EXTRA_HOUR, hour)
                .putExtra(AlarmClock.EXTRA_MINUTES, minute)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "نور")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (intent.resolveActivity(activity.getPackageManager()) == null) {
            return "مفيش تطبيق منبه على الموبايل.";
        }
        try {
            activity.startActivity(intent);
            // SKIP_UI means the clock app sets it without taking the screen, but
            // there is no public way to read the alarm back, so the sentence says
            // what actually happened rather than what we hope happened.
            return "طلبت منبه " + clockText(hour, minute) + " من تطبيق الساعة.";
        } catch (RuntimeException e) {
            return "مقدرتش أظبط المنبه.";
        }
    }

    public static String timer(Activity activity, int seconds) {
        Intent intent = new Intent(AlarmClock.ACTION_SET_TIMER)
                .putExtra(AlarmClock.EXTRA_LENGTH, seconds)
                .putExtra(AlarmClock.EXTRA_MESSAGE, "نور")
                .putExtra(AlarmClock.EXTRA_SKIP_UI, true);
        if (intent.resolveActivity(activity.getPackageManager()) == null) {
            return "مفيش مؤقت على الموبايل.";
        }
        try {
            activity.startActivity(intent);
            return "طلبت مؤقت " + minutes(seconds) + " من تطبيق الساعة.";
        } catch (RuntimeException e) {
            return "مقدرتش أشغل المؤقت.";
        }
    }

    public static String dial(Activity activity, String number) {
        Intent intent = new Intent(Intent.ACTION_DIAL, Uri.parse("tel:" + number));
        if (intent.resolveActivity(activity.getPackageManager()) == null) return null;
        try {
            activity.startActivity(intent);
            return "الرقم جاهز، دوس اتصال.";
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String sms(Activity activity, String number, String body) {
        Intent intent = new Intent(Intent.ACTION_SENDTO, Uri.parse("smsto:" + number));
        if (body != null && !body.isEmpty()) intent.putExtra("sms_body", body);
        if (intent.resolveActivity(activity.getPackageManager()) == null) return null;
        try {
            activity.startActivity(intent);
            return "الرسالة جاهزة، دوس بعت.";
        } catch (RuntimeException e) {
            return null;
        }
    }

    public static String camera(Activity activity) {
        Intent intent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
        if (intent.resolveActivity(activity.getPackageManager()) == null) {
            String pkg = AppIndex.resolve(activity, "الكاميرا");
            return pkg == null ? "مفيش كاميرا على الموبايل." : openApp(activity, pkg);
        }
        try {
            activity.startActivity(intent);
            return "الكاميرا فتحت.";
        } catch (RuntimeException e) {
            return "مقدرتش أفتح الكاميرا.";
        }
    }

    /** which: "wifi", "bluetooth" or "display". These open the panel, not the switch. */
    public static String panel(Activity activity, String which) {
        Intent intent;
        try {
            if ("wifi".equals(which)) {
                intent = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                        ? new Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                        : new Intent(Settings.ACTION_WIFI_SETTINGS);
            } else if ("bluetooth".equals(which)) {
                // API 34 has no bluetooth panel, and opening the settings screen
                // would take him out of the app. So this refuses instead.
                return null;
            } else {
                intent = new Intent(Settings.ACTION_DISPLAY_SETTINGS);
            }
        } catch (RuntimeException e) {
            return "الشاشة دي مش موجودة على الموبايل.";
        }
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        try {
            activity.startActivity(intent);
        } catch (RuntimeException e) {
            return "مقدرتش أفتح الإعدادات.";
        }
        if ("wifi".equals(which)) return "فتحت لوحة الواي فاي فوق الشاشة.";
        return "فتحت إعدادات الشاشة.";
    }

    public static String brightness(Activity activity, int percent) {
        if (!Settings.System.canWrite(activity)) {
            // Opening the display settings would take the screen from him. Refuse
            // and say what is missing instead.
            return "محتاجة إذن تعديل الإعدادات عشان أظبط النور. افتحه من إعدادات التطبيق.";
        }
        try {
            int value = Math.max(1, Math.min(255, percent * 255 / 100));
            Settings.System.putInt(activity.getContentResolver(),
                    Settings.System.SCREEN_BRIGHTNESS, value);
            return "ظبطت النور على " + percent + " في المية.";
        } catch (RuntimeException e) {
            return panel(activity, "display");
        }
    }

    static String minutes(int seconds) {
        if (seconds % 3600 == 0) return (seconds / 3600) + " ساعة";
        if (seconds % 60 == 0) return (seconds / 60) + " دقيقة";
        return seconds + " ثانية";
    }

    static String clockText(int hour, int minute) {
        int h12 = hour % 12 == 0 ? 12 : hour % 12;
        String suffix = hour < 12 ? "الصبح" : (hour < 17 ? "بعد الضهر" : "بالليل");
        String mm = minute == 0 ? "" : " و" + minute;
        return h12 + mm + " " + suffix;
    }
}
