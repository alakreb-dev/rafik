package com.wanis.app.wake;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Intent;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.util.Log;

import com.wanis.app.schedule.ReminderScheduler;

/**
 * The always-on part: one service, one notification, one microphone, and it only
 * ever listens for her name.
 *
 * The rule this class exists to keep: while she is idle the microphone belongs to
 * the wake detector and to nothing else. Nothing is recorded, nothing is
 * transcribed, nothing is uploaded. When the phrase is heard the detector is
 * stopped *first* - two things cannot own the microphone - and the app's normal
 * listening takes over. When that conversation ends the detector gets it back.
 *
 * Turning the switch off stops this service and closes the microphone.
 */
public class WakeService extends Service implements WakeDetector.Listener {

    private static final String TAG = "NourWake";
    public static final String ACTION_START = "com.wanis.app.WAKE_START";
    public static final String ACTION_STOP = "com.wanis.app.WAKE_STOP";
    /** The conversation is over; take the microphone back. */
    public static final String ACTION_RESUME = "com.wanis.app.WAKE_RESUME";
    /** The screen is open, so the app's own listening owns the microphone. */
    public static final String ACTION_PAUSE = "com.wanis.app.WAKE_PAUSE";
    private static final int NOTIFICATION_ID = 42;
    /** If the app never tells us the conversation ended, listening comes back anyway. */
    private static final long RESUME_AFTER_MS = 75_000;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable resume = new Runnable() {
        @Override
        public void run() {
            listen();
        }
    };

    private WakeDetector detector;

    /**
     * Whether a detector that can actually hear exists in this build. The seam's
     * own answer, asked without starting a service or opening a microphone, so the
     * screen can decide between sleeping and staying awake.
     */
    public static boolean detectorAvailable() {
        return new NoWakeDetector().isAvailable();
    }
    private WakePrefs prefs;
    private String status = "بتسمع اسمها";

    @Override
    public void onCreate() {
        super.onCreate();
        prefs = new WakePrefs(this);
        detector = new NoWakeDetector();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();

        if (ACTION_STOP.equals(action)) {
            shutdown();
            return START_NOT_STICKY;
        }
        if (ACTION_PAUSE.equals(action)) {
            // The app is on screen and listening for a whole sentence; the wake
            // detector lets go of the microphone rather than fight it for it.
            main.removeCallbacks(resume);
            if (detector != null) detector.stop();
            status = "الشاشة مفتوحة";
            if (prefs.enabled()) {
                startForegroundCompat();
                notifyStatus();
            }
            return START_STICKY;
        }
        if (ACTION_RESUME.equals(action)) {
            main.removeCallbacks(resume);
            listen();
            return START_STICKY;
        }
        if (!prefs.enabled()) {
            stopSelf();
            return START_NOT_STICKY;
        }
        startForegroundCompat();
        listen();
        return START_STICKY;
    }

    /** Takes the microphone for the wake word, or says why it cannot. */
    private void listen() {
        if (!prefs.enabled()) {
            shutdown();
            return;
        }
        main.removeCallbacks(resume);
        if (detector.isRunning()) return;
        detector.start(this);
        if (detector.isRunning()) {
            status = "بتسمع اسمها";
            notifyStatus();
        }
    }

    @Override
    public void onWakeWord() {
        Log.i(TAG, "wake word heard");
        // Stop first: the recogniser is about to want the microphone.
        detector.stop();
        status = "بتكلم";
        notifyStatus();

        Intent open = new Intent();
        open.setClassName(this, "com.wanis.app.MainActivity");
        open.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        open.putExtra("woken", true);
        try {
            startActivity(open);
        } catch (Throwable t) {
            Log.w(TAG, "could not bring the app up", t);
        }
        main.removeCallbacks(resume);
        main.postDelayed(resume, RESUME_AFTER_MS);
    }

    @Override
    public void onUnavailable(String reason) {
        Log.i(TAG, "wake word unavailable: " + reason);
        status = reason;
        notifyStatus();
        // No detector means no reason to hold a foreground service or a microphone.
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    @Override
    public void onDestroy() {
        main.removeCallbacks(resume);
        if (detector != null) detector.stop();
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    // ----------------------------------------------------------- notification

    private void shutdown() {
        main.removeCallbacks(resume);
        if (detector != null) detector.stop();
        prefs.setEnabled(false);
        stopForeground(STOP_FOREGROUND_REMOVE);
        stopSelf();
    }

    private void startForegroundCompat() {
        new ReminderScheduler(this).ensureChannel();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(), 
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE);
        } else {
            startForeground(NOTIFICATION_ID, buildNotification());
        }
    }

    private void notifyStatus() {
        try {
            android.app.NotificationManager manager =
                    (android.app.NotificationManager) getSystemService(NOTIFICATION_SERVICE);
            if (manager != null) manager.notify(NOTIFICATION_ID, buildNotification());
        } catch (Throwable t) {
            Log.w(TAG, "could not update the notification", t);
        }
    }

    private Notification buildNotification() {
        Intent open = new Intent();
        open.setClassName(this, "com.wanis.app.MainActivity");
        PendingIntent openPending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        Intent stop = new Intent(this, WakeService.class).setAction(ACTION_STOP);
        PendingIntent stopPending = PendingIntent.getService(this, 1, stop,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);

        return new Notification.Builder(this, ReminderScheduler.CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_btn_speak_now)
                .setContentTitle("نور مستنية اسمها")
                .setContentText(status + " — المايك مفتوح لكلمة التنبيه بس")
                .setOngoing(true)
                .setContentIntent(openPending)
                .addAction(new Notification.Action.Builder(null, "وقف", stopPending).build())
                .build();
    }
}
