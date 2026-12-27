package com.nexus.companion;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.nexus.companion.asr.OnDeviceEngine;
import com.nexus.companion.asr.SpeechEngine;
import com.nexus.companion.brain.Brain;
import com.nexus.companion.face.FaceView;
import com.nexus.companion.schedule.ReminderScheduler;
import com.nexus.companion.schedule.ReminderStore;

import java.util.ArrayList;
import java.util.Locale;

/**
 * The app: a native face, native speech, native memory. No WebView, no HTML.
 *
 * Landscape, immersive, face only. It hears whenever it is open, stops the
 * moment he speaks, and answers in the same language it heard.
 *
 * NOT RUN ON A DEVICE. There is no emulator on the machine this was written on,
 * so every failure path here is a guess until he opens it - which is why the
 * error surface is a real Arabic sentence on screen rather than a log line.
 */
public class MainActivity extends Activity implements SpeechEngine.Listener {

    private FaceView face;
    private TextView errorLayer;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SpeechRecognizer recognizer;
    private SpeechEngine engine;
    private final Brain brain = new Brain();
    private ReminderStore store;
    private ReminderScheduler scheduler;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String language = "ar-EG";
    private boolean speaking = false;
    private boolean listening = false;

    private static final int REQ_MIC = 41;
    private static final int REQ_NOTIF = 42;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        store = new ReminderStore(this);
        scheduler = new ReminderScheduler(this);
        scheduler.ensureChannel();

        FrameLayout root = new FrameLayout(this);
        face = new FaceView(this);
        root.addView(face, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        goImmersive();
        applyDebugStateFromIntent();
        reportMissed();
        startListeningService();

        tts = new TextToSpeech(this, status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) applyVoice(language);
            else showError("مفيش صوت على الجهاز. هرد عليك بالكتابة بس.");
        });

        askInOrder();
        face.setFaceState(FaceView.State.LISTENING);
    }

    // ------------------------------------------------------------ permissions

    private void askInOrder() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !scheduler.canScheduleExact()) {
            dialog("التذكير في وقته",
                    "محتاج إذن \"المنبهات والتذكيرات\" عشان التذكير يجي في وقته وانا مقفول.",
                    "افتح الإعدادات", () -> {
                        Intent i = scheduler.exactAlarmSettingsIntent();
                        if (i != null) startActivity(i);
                    }, "بعدين", this::askNotifications);
            return;
        }
        askNotifications();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            dialog("الإشعارات",
                    "من غير الإشعارات التذكير هيحصل ومش هتشوفه.",
                    "تمام", () -> requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF),
                    "لا", this::askMic);
            return;
        }
        askMic();
    }

    private void askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            dialog("المايك", "عشان أسمعك. من غيره مفيش كلام.",
                    "تمام", () -> requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC),
                    "لا", () -> showError("من غير المايك مش هسمعك. تقدر تفتحه من إعدادات التطبيق."));
            return;
        }
        beginHearing();
    }

    private void beginHearing() {
        if (engine != null) return;
        engine = new OnDeviceEngine();
        if (!engine.isAvailable(this)) {
            showError("الموبايل ده مفيهوش خدمة استماع. مش هقدر أسمعك.");
            face.setFaceState(FaceView.State.IDLE);
            return;
        }
        engine.start(this, this);
    }

    // ---------------------------------------------------------------- hearing

    /** Barge-in: he spoke, so stop talking, mid-sentence. */
    @Override
    public void onSpeechStarted() {
        if (speaking) {
            if (ttsReady) tts.stop();
            speaking = false;
        }
        ui.post(() -> face.setFaceState(FaceView.State.LISTENING));
    }

    @Override
    public void onPartial(SpeechEngine.Result result) {
        ui.post(() -> face.setFaceState(FaceView.State.THINKING));
    }

    @Override
    public void onFinal(SpeechEngine.Result result) {
        final String heard = result.text == null ? "" : result.text.trim();
        if (heard.isEmpty()) return;
        if (result.languageTag != null && !result.languageTag.equals(language)) {
            language = result.languageTag;
            if (ttsReady) applyVoice(language);
        }
        ui.post(() -> {
            face.setFaceState(FaceView.State.THINKING);
            Brain.Reply reply = brain.reply(heard);
            if (reply.reminderAt > 0) {
                String id = "r" + System.currentTimeMillis();
                ReminderStore.Reminder record = store.add(id, reply.reminderText, reply.text, reply.reminderAt);
                ReminderScheduler.Result scheduled = scheduler.schedule(record);
                if (scheduled == ReminderScheduler.Result.NEEDS_EXACT_ALARM_PERMISSION) {
                    showError("هفضل فاكر التذكير، بس من غير إذن المنبهات ممكن يتأخر. "
                            + "افتحه من إعدادات التطبيق.");
                } else if (scheduled == ReminderScheduler.Result.NEEDS_NOTIFICATIONS) {
                    showError("التذكير اتسجل، بس من غير إشعارات مش هتشوفه.");
                }
            }
            // The face changes at the reply beat and holds through the spoken
            // response: the expression is tied to what he said, not to a drift.
            face.setFaceState(expressionFor(reply.expression));
            speak(reply.text);
        });
    }

    @Override
    public void onError(String message) {
        ui.post(() -> {
            showError(message);
            face.setFaceState(FaceView.State.IDLE);
        });
    }

    @Override
    public void onClosed() {
        ui.post(() -> face.setFaceState(FaceView.State.IDLE));
    }

    // ----------------------------------------------------------------- voice

    private void applyVoice(String tag) {
        Locale locale = Locale.forLanguageTag(tag);
        int result = tts.setLanguage(locale);
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            showError("مفيش صوت عربي على الجهاز. الكلام هيظهر بس مش هتسمعه.");
        }
    }

    private void speak(String text) {
        if (!ttsReady) { face.setFaceState(FaceView.State.IDLE); return; }
        speaking = true;
        face.setFaceState(FaceView.State.SPEAKING);
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rafik");
        // The engine gives no viseme data: drive the mouth on word boundaries
        // where available, otherwise on a steady cadence.
        tts.setOnUtteranceProgressListener(new android.speech.tts.UtteranceProgressListener() {
            @Override public void onStart(String id) { }
            @Override public void onDone(String id) {
                speaking = false;
                ui.post(() -> { face.setMouth(0); face.setFaceState(FaceView.State.LISTENING); });
            }
            @Override public void onError(String id) {
                speaking = false;
                ui.post(() -> face.setFaceState(FaceView.State.LISTENING));
            }
            @Override public void onRangeStart(String id, int start, int end, int frame) {
                ui.post(() -> face.setMouth(0.55f + (float) Math.random() * 0.35f));
                ui.postDelayed(() -> face.setMouth(0.1f), 90);
            }
        });
    }

    private FaceView.State expressionFor(String expression) {
        if (expression == null) return FaceView.State.LISTENING;
        switch (expression) {
            case "happy": return FaceView.State.CONTENT;
            case "heart": return FaceView.State.HEART;
            case "sad": return FaceView.State.SAD;
            case "confused": return FaceView.State.CONFUSED;
            case "annoyed": return FaceView.State.SKEPTICAL;
            case "surprised": return FaceView.State.CONFUSED;
            default: return FaceView.State.LISTENING;
        }
    }

    /** adb: am start -n com.nexus.rafik/com.nexus.companion.MainActivity --es state HEART */
    private void applyDebugStateFromIntent() {
        if (!BuildConfig.DEBUG) return;   // a published hook any app could send; debug builds only
        String requested = getIntent() == null ? null : getIntent().getStringExtra("state");
        if (requested == null) return;
        try {
            face.setFaceState(FaceView.State.valueOf(requested.toUpperCase(Locale.ROOT)));
        } catch (IllegalArgumentException ignored) {
            showError("مفيش حالة اسمها " + requested);
        }
    }

    // -------------------------------------------------------------- failures

    private void showError(String message) {
        runOnUiThread(() -> {
            if (errorLayer == null) {
                errorLayer = new TextView(this);
                errorLayer.setTextSize(TypedValue.COMPLEX_UNIT_SP, 17);
                errorLayer.setTextColor(0xFFFFD9A8);
                errorLayer.setGravity(Gravity.CENTER);
                errorLayer.setPadding(48, 48, 48, 48);
                errorLayer.setBackgroundColor(0xE6000000);
                errorLayer.setOnClickListener(v -> {
                    ((ViewGroup) errorLayer.getParent()).removeView(errorLayer);
                    errorLayer = null;
                });
                ((ViewGroup) face.getParent()).addView(errorLayer, new FrameLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
                        Gravity.BOTTOM));
            }
            errorLayer.setText(message + "\n\n(دوس عشان تخفيها)");
        });
    }

    private void reportMissed() {
        java.util.List<ReminderStore.Reminder> missed = store.markMissed();
        if (missed.isEmpty()) return;
        StringBuilder sb = new StringBuilder("تذكيرات فاتت وانت مش فاتح:\n");
        for (ReminderStore.Reminder r : missed) sb.append("• ").append(r.text).append("\n");
        ui.postDelayed(() -> showError(sb.toString()), 800);
    }

    private void startListeningService() {
        Intent intent = new Intent(this, ListeningService.class)
                .setAction(ListeningService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    @SuppressWarnings("deprecation")   // the pre-R path is the only place the old flags are used
    private void goImmersive() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            android.view.WindowInsetsController controller = getWindow().getInsetsController();
            if (controller != null) {
                controller.hide(android.view.WindowInsets.Type.systemBars());
                controller.setSystemBarsBehavior(
                        android.view.WindowInsetsController.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE);
            }
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                            | View.SYSTEM_UI_FLAG_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                            | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                            | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    private interface Action { void run(); }

    private void dialog(String title, String message, String positive, Action onPositive,
                        String negative, Action onNegative) {
        new AlertDialog.Builder(this)
                .setTitle(title)
                .setMessage(message)
                .setPositiveButton(positive, (d, w) -> onPositive.run())
                .setNegativeButton(negative, (d, w) -> onNegative.run())
                .show();
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_NOTIF) askMic();
        if (requestCode == REQ_MIC) {
            if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) beginHearing();
            else showError("من غير المايك مش هسمعك.");
        }
    }

    @Override
    protected void onDestroy() {
        if (engine != null) engine.stop();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }
}
