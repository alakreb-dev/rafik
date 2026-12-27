package com.wanis.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.wanis.app.asr.OnDeviceEngine;
import com.wanis.app.asr.SpeechEngine;
import com.wanis.app.audio.BargeIn;
import com.wanis.app.brain.BrainEngine;
import com.wanis.app.brain.RulesBrain;
import com.wanis.app.face.FaceView;
import com.wanis.app.schedule.ReminderScheduler;
import com.wanis.app.schedule.ReminderStore;

import java.util.List;
import java.util.Locale;

/**
 * The app: a native face, native speech, native memory. No WebView, no HTML.
 *
 * Landscape, immersive, face only. It hears whenever it is open, answers once,
 * and while it is answering it is deaf - the phone's own speaker through a
 * recogniser with no echo cancellation is what cut 0.3.0 off after one syllable
 * and made it answer its own reply.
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
    private SpeechEngine engine;
    private final BrainEngine brain = new RulesBrain();
    private ReminderStore store;
    private ReminderScheduler scheduler;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private String language = "ar-EG";
    private boolean speaking = false;

    /** One utterance, one reply: set when a turn is accepted, cleared after speech. */
    private boolean busy = false;
    /** What we last heard and when, so a repeated final cannot answer twice. */
    private String lastHeardKey = "";
    private long lastHeardAt = 0L;
    /** What we last said, so our own voice coming back is not a new turn. */
    private String lastSpokenKey = "";
    /** The utterance id we are waiting on; a stale id must not end the new one. */
    private String currentUtterance = null;
    /** The interruption path while the voice plays; null when this phone has none. */
    private BargeIn barge = null;
    private boolean bargeUnavailable = false;

    private static final long DEDUPE_WINDOW_MS = 3000;
    /** Quiet time after the voice stops before a new turn can start. */
    private static final long SETTLE_AFTER_SPEECH_MS = 500;

    private static final int REQ_MIC = 41;
    private static final int REQ_NOTIF = 42;

    /**
     * Registered once, at init. Registering it inside speak() (0.3.0) could miss
     * onStart/onDone on a short reply and leave the app deaf forever.
     */
    private final UtteranceProgressListener progress = new UtteranceProgressListener() {
        @Override public void onStart(String id) { }

        @Override public void onDone(String id) { finishSpeaking(id); }

        @Override public void onError(String id) { finishSpeaking(id); }

        @Override public void onError(String id, int errorCode) {
            android.util.Log.w("Wanees", "tts error " + errorCode + " on " + id);
            finishSpeaking(id);
        }

        @Override public void onRangeStart(String id, int start, int end, int frame) {
            ui.post(() -> face.setMouth(0.55f + (float) Math.random() * 0.35f));
            ui.postDelayed(() -> face.setMouth(0.1f), 90);
        }
    };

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
            if (ttsReady) {
                tts.setOnUtteranceProgressListener(progress);
                applyVoice(language);
            } else {
                showError("مفيش صوت على الجهاز. هرد عليك بالكتابة بس.");
            }
        });

        // Tapping the face is the one interruption that cannot misfire: it is
        // his finger, not a guess about what the microphone heard.
        face.setOnClickListener(v -> stopSpeaking());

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

    /** Barge-in, if an engine ever reports it. The on-device engine does not. */
    @Override
    public void onSpeechStarted() {
        stopSpeaking();
    }

    @Override
    public void onPartial(SpeechEngine.Result result) {
        if (busy) return;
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

        // One utterance must produce exactly one reply.
        if (busy) return;
        if (isOurOwnVoice(heard)) return;
        if (isRepeatOfLast(heard)) return;

        busy = true;
        lastHeardKey = key(heard);
        lastHeardAt = System.currentTimeMillis();

        ui.post(() -> {
            face.setFaceState(FaceView.State.THINKING);
            BrainEngine.Reply reply;
            try {
                reply = brain.reply(heard);
            } catch (RuntimeException e) {
                // A brain that throws must still leave one clean sentence.
                android.util.Log.w("Wanees", "brain failed: " + e);
                reply = new BrainEngine.Reply("حصلت مشكلة عندي. قول تاني.", "confused");
            }
            if (reply == null || reply.text == null || reply.text.trim().isEmpty()) {
                reply = new BrainEngine.Reply("مش فاهمك. قول تاني.", "confused");
            }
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

    /**
     * Pick the best voice the engine actually has: exact ar-EG first, then any
     * Arabic, then the engine default. Report what was chosen, because "the voice
     * is bad" is usually "the phone has no Egyptian voice at all".
     */
    private void applyVoice(String tag) {
        int result = tts.setLanguage(Locale.forLanguageTag(tag));
        java.util.Set<Locale> available = tts.getAvailableLanguages();
        String chosen = "الافتراضي";
        if (available != null && !available.isEmpty()) {
            Locale exact = null, arabic = null;
            for (Locale l : available) {
                String t = l.toLanguageTag().toLowerCase(Locale.ROOT);
                if (t.equals("ar-eg")) exact = l;
                else if (arabic == null && t.startsWith("ar")) arabic = l;
            }
            if (exact != null) { tts.setLanguage(exact); chosen = "ar-EG"; }
            else if (arabic != null) { tts.setLanguage(arabic); chosen = arabic.toLanguageTag(); }
        }
        tts.setSpeechRate(0.92f);    // slightly slower reads Egyptian more naturally
        tts.setPitch(1.0f);
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) {
            showError("مفيش صوت عربي على الجهاز (الصوت المستخدم: " + chosen + "). "
                    + "هتلاقي الكلام مكتوب بس مش مسموع.");
        }
    }

    /**
     * Punctuation is for reading, not for speaking - and so is markdown. The
     * local brain never emits either, but a model-backed brain might, and a
     * spoken reply must never contain a symbol that only makes sense on screen.
     */
    private static String forSpeech(String text) {
        return text
                .replace("؟", ".").replace("!", ".").replace("…", ".")
                .replace("#", "").replace("*", "").replace("_", "")
                .replace("`", "").replace(">", "").replace("•", "")
                .replace("\n", " ")
                .replaceAll("\\s+", " ")
                .trim();
    }

    private void speak(String text) {
        if (text == null || text.trim().isEmpty()) { finishTurn(); return; }
        if (!ttsReady) {
            face.setFaceState(FaceView.State.IDLE);
            finishTurn();
            return;
        }
        lastSpokenKey = key(text);
        speaking = true;
        face.setFaceState(FaceView.State.SPEAKING);
        // The mic closes here, before a single sound is made - not after.
        if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setSpeaking(true);

        String id = "wanees-" + System.currentTimeMillis();
        currentUtterance = id;
        // One utterance, flushed: queuing a second would cut the first off.
        int started = tts.speak(forSpeech(text), TextToSpeech.QUEUE_FLUSH, null, id);
        if (started == TextToSpeech.ERROR) {
            android.util.Log.w("Wanees", "tts refused the utterance");
            finishSpeaking(id);
            return;
        }
        // The recogniser is closed; a raw, echo-cancelled stream listens for him
        // talking over the voice. Tapping the face works either way.
        startBargeIn();
    }

    /**
     * Interruption while the voice plays. Uses its own AudioRecord with the
     * platform echo canceller, because the recogniser cannot tell the speaker
     * from him. If this phone has no canceller, the mic stays closed for the
     * whole reply and the tap is the only way in - that is the fallback, not a
     * failure.
     */
    private void startBargeIn() {
        if (barge != null || bargeUnavailable) return;
        if (!BargeIn.possible()) {
            bargeUnavailable = true;
            android.util.Log.i("Wanees", "no echo canceller: barge-in off, tap only");
            return;
        }
        barge = new BargeIn(new BargeIn.Callback() {
            @Override
            public void onBargeIn() {
                ui.post(MainActivity.this::stopSpeaking);
            }

            @Override
            public void onUnavailable(String reason) {
                bargeUnavailable = true;
                android.util.Log.i("Wanees", "barge-in unavailable: " + reason);
                ui.post(() -> barge = null);
            }
        });
        barge.start();
    }

    private void stopBargeIn() {
        if (barge == null) return;
        BargeIn b = barge;
        barge = null;
        b.stop();
    }

    /** He tapped the face: stop mid-sentence, immediately, and go back to listening. */
    private void stopSpeaking() {
        if (!speaking) return;
        if (ttsReady) tts.stop();
        finishSpeaking(currentUtterance);
    }

    /** The voice for this utterance ended (or failed). Only the live id counts. */
    private void finishSpeaking(String id) {
        if (id != null && currentUtterance != null && !id.equals(currentUtterance)) return;
        currentUtterance = null;
        ui.post(() -> {
            stopBargeIn();                     // release the microphone first
            speaking = false;
            if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setSpeaking(false);
            face.setMouth(0);
            face.setFaceState(FaceView.State.LISTENING);
            // The turn stays locked through the settle window, so the speaker's
            // tail cannot start a new one.
            ui.postDelayed(this::finishTurn, SETTLE_AFTER_SPEECH_MS);
        });
    }

    private void finishTurn() {
        busy = false;
    }

    // ------------------------------------------------------- one reply only

    /** Normalised comparison form: no diacritics, no punctuation, single spaces. */
    private static String key(String text) {
        if (text == null) return "";
        StringBuilder sb = new StringBuilder();
        for (char c : text.toCharArray()) {
            if (c >= '\u064B' && c <= '\u0652') continue;          // harakat
            if (c == 'أ' || c == 'إ' || c == 'آ' || c == 'ٱ') { sb.append('ا'); continue; }
            if (c == 'ى') { sb.append('ي'); continue; }
            if (c == 'ة') { sb.append('ه'); continue; }
            if (Character.isLetterOrDigit(c) || Character.isWhitespace(c)) sb.append(Character.toLowerCase(c));
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    /** The recogniser handing our own reply back to us as if he had said it. */
    private boolean isOurOwnVoice(String heard) {
        String h = key(heard);
        if (h.isEmpty() || lastSpokenKey.isEmpty()) return false;
        if (h.equals(lastSpokenKey)) return true;
        // A fragment of it: the recogniser often returns the tail only.
        return h.length() >= 8 && lastSpokenKey.contains(h);
    }

    /** The same final delivered twice for one thing he said. */
    private boolean isRepeatOfLast(String heard) {
        if (lastHeardKey.isEmpty()) return false;
        if (System.currentTimeMillis() - lastHeardAt > DEDUPE_WINDOW_MS) return false;
        return key(heard).equals(lastHeardKey);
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

    /** adb: am start -n <package>/com.wanis.app.MainActivity --es state HEART */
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
        List<ReminderStore.Reminder> missed = store.markMissed();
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
    protected void onPause() {
        // Leaving the screen stops the voice; the turn unlocks so coming back
        // does not leave it permanently deaf.
        if (speaking) stopSpeaking();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopBargeIn();
        if (engine != null) engine.stop();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }
}
