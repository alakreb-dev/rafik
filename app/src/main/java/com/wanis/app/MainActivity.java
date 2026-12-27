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
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.TextView;

import com.wanis.app.actions.Actions;
import com.wanis.app.asr.OnDeviceEngine;
import com.wanis.app.asr.SpeechEngine;
import com.wanis.app.audio.BargeIn;
import com.wanis.app.brain.BrainEngine;
import com.wanis.app.brain.RulesBrain;
import com.wanis.app.face.FaceView;
import com.wanis.app.permissions.Permissions;
import com.wanis.app.schedule.ReminderScheduler;
import com.wanis.app.schedule.ReminderStore;
import com.wanis.app.voice.Speech;

import java.util.List;
import java.util.Locale;

/**
 * The app: a native face, native speech, native memory. No WebView, no HTML.
 *
 * Landscape, immersive, face only. It hears whenever it is open, answers once,
 * and while it is answering it is deaf to the recogniser - the phone's own
 * speaker through a recogniser with no echo cancellation is what cut 0.3.0 off
 * after one syllable and made it answer its own reply.
 *
 * The voice is the neural Egyptian one when there is a network and the phone's
 * own engine when there is not; nothing local depends on the network being there.
 *
 * NOT RUN ON A DEVICE. There is no emulator on the machine this was written on,
 * so every failure path here is a guess until he opens it - which is why the
 * error surface is a real Arabic sentence on screen rather than a log line.
 */
public class MainActivity extends Activity implements SpeechEngine.Listener {

    private FaceView face;
    private TextView errorLayer;
    private Speech speech;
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
    /** The interruption path while the voice plays; null when this phone has none. */
    private BargeIn barge = null;
    private boolean bargeUnavailable = false;
    private boolean toldNoArabicVoice = false;

    private static final long DEDUPE_WINDOW_MS = 3000;
    /** Quiet time after the voice stops before a new turn can start. */
    private static final long SETTLE_AFTER_SPEECH_MS = 500;

    /** One code for the whole batch, and for anything asked later. */
    private static final int REQ_PERMISSIONS = 41;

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

        speech = new Speech(this, new Speech.Listener() {
            @Override
            public void onStart() {
                ui.post(() -> {
                    speaking = true;
                    face.setFaceState(FaceView.State.SPEAKING);
                    // The mic closes here, before a single sound is made.
                    if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setSpeaking(true);
                    startBargeIn();
                });
            }

            @Override
            public void onDone() {
                ui.post(MainActivity.this::finishSpeaking);
            }

            @Override
            public void onError(String why) {
                ui.post(() -> {
                    showError(why);
                    finishSpeaking();
                });
            }

            @Override
            public void onVoice(String which) {
                android.util.Log.i("Nour", "voice: " + which);
            }

            @Override
            public void onNoArabicVoice() {
                if (toldNoArabicVoice) return;
                toldNoArabicVoice = true;
                ui.post(() -> showError("الموبايل مفيهوش صوت عربي، ومفيش نت للصوت الأونلاين. "
                        + "هكتب الرد على الشاشة."));
            }
        });
        speech.setLanguage(language);

        // Tapping the face is the one interruption that cannot misfire: it is
        // his finger, not a guess about what the microphone heard.
        face.setOnClickListener(v -> stopSpeaking());

        askEverything();
        face.setFaceState(FaceView.State.LISTENING);
    }

    // ------------------------------------------------------------ permissions

    /**
     * The permission wall: everything asked once, at first launch, in one pass.
     *
     * The face is already drawn and the app already works behind this - a
     * dismissal can only remove a feature, never block the app. Every branch has a
     * way forward, so the sequence cannot deadlock however he answers.
     */
    private void askEverything() {
        List<String> askable = new java.util.ArrayList<>();
        if (!Permissions.granted(this, Permissions.RECORD_AUDIO)
                && Permissions.shouldAsk(this, Permissions.RECORD_AUDIO)) {
            askable.add(Permissions.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && !Permissions.granted(this, Permissions.POST_NOTIFICATIONS)
                && Permissions.shouldAsk(this, Permissions.POST_NOTIFICATIONS)) {
            askable.add(Permissions.POST_NOTIFICATIONS);
        }
        if (!askable.isEmpty()) {
            // One call: the system queues them and shows them in sequence.
            requestPermissions(askable.toArray(new String[0]), REQ_PERMISSIONS);
            return;
        }
        askSpecialAccess();
    }

    /** The ones that cannot be part of a runtime batch: each has its own screen. */
    private void askSpecialAccess() {
        if (Permissions.shouldAsk(this, Permissions.EXACT_ALARM)) {
            askFor(Permissions.EXACT_ALARM, this::askSpecialAccess);
            return;
        }
        if (Permissions.shouldAsk(this, Permissions.FULL_SCREEN_INTENT)) {
            askFor(Permissions.FULL_SCREEN_INTENT, this::askSpecialAccess);
            return;
        }
        if (Permissions.shouldAsk(this, Permissions.WRITE_SETTINGS)) {
            askFor(Permissions.WRITE_SETTINGS, this::askSpecialAccess);
            return;
        }
        startHearingIfAllowed();
    }

    /** Says what the permission is for, then offers it - or moves on if he says no. */
    private void askFor(String permission, Runnable next) {
        dialog("إذن " + Permissions.name(permission),
                Permissions.blockedSentence(this, permission),
                "افتح", () -> {
                    Permissions.open(this, permission, REQ_PERMISSIONS);
                    ui.postDelayed(next, 600);
                },
                "بعدين", () -> {
                    Permissions.noteRefusal(this, permission);
                    next.run();
                });
    }

    private void startHearingIfAllowed() {
        if (Permissions.granted(this, Permissions.RECORD_AUDIO)) {
            beginHearing();
        } else {
            showError("من غير المايك مش هسمعك. تقدر تفتحه من إعدادات التطبيق.");
        }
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
        // What the recogniser actually returned. The only way to tune the opening
        // phrase against a recogniser with no Egyptian model: logcat, never screen.
        android.util.Log.i("Nour", "heard: " + heard);
        if (result.languageTag != null && !result.languageTag.equals(language)) {
            language = result.languageTag;
            speech.setLanguage(language);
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
            // A command is a different request from a question: it goes to the
            // phone first, and only what is not a command reaches the brain.
            Actions.Outcome acted = Actions.act(this, heard);
            if (acted != null) {
                face.setFaceState(expressionFor(acted.expression));
                speak(acted.spoken);
                if (acted.permission != null) offerPermission(acted.permission);
                return;
            }
            BrainEngine.Reply reply;
            try {
                reply = brain.reply(heard);
            } catch (RuntimeException e) {
                // A brain that throws must still leave one clean sentence.
                android.util.Log.w("Nour", "brain failed: " + e);
                reply = new BrainEngine.Reply("حصلت مشكلة عندي. قول تاني.", "confused");
            }
            if (reply == null || reply.text == null || reply.text.trim().isEmpty()) {
                reply = new BrainEngine.Reply("مش فاهماك. قولي تاني.", "confused");
            }
            if (reply.reminderAt > 0) {
                String id = "r" + System.currentTimeMillis();
                ReminderStore.Reminder record = store.add(id, reply.reminderText, reply.text, reply.reminderAt);
                ReminderScheduler.Result scheduled = scheduler.schedule(record);
                if (scheduled == ReminderScheduler.Result.NEEDS_EXACT_ALARM_PERMISSION) {
                    showError("هفضل فاكرة التذكير، بس من غير إذن المنبهات ممكن يتأخر. "
                            + "افتحه من إعدادات التطبيق.");
                } else if (scheduled == ReminderScheduler.Result.NEEDS_NOTIFICATIONS) {
                    showError("التذكير اتسجل، بس من غير إشعارات مش هتشوفه.");
                }
            }
            // The face changes at the reply beat and holds through the spoken
            // response: the expression is tied to what he said, not to a drift.
            face.setFaceState(expressionFor(reply.expression));
            speak(reply.text, reply.parts, styleFor(reply.expression));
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
        speak(text, null, "normal");
    }

    /**
     * A reply may arrive in pieces (the pause after the opening line) and with a
     * tone (the expression). Both go to the voice: the same words in the same
     * voice for every mood is what makes an assistant sound like a machine.
     */
    private void speak(String text, String[] parts, String style) {
        if (text == null || text.trim().isEmpty()) { finishTurn(); return; }
        lastSpokenKey = key(text);
        if (parts != null && parts.length > 0) {
            String[] clean = new String[parts.length];
            for (int i = 0; i < parts.length; i++) clean[i] = forSpeech(parts[i]);
            speech.speakParts(clean, style);
        } else {
            speech.speak(forSpeech(text), style);
        }
    }

    /** The brain's expression, as a tone of voice. */
    private static String styleFor(String expression) {
        if (expression == null) return "normal";
        switch (expression) {
            case "happy": case "heart": return "warm";
            case "annoyed": return "tease";
            case "sad": return "calm";
            case "confused": return "calm";
            case "surprised": return "excited";
            default: return "normal";
        }
    }

    /** He tapped the face: stop mid-sentence, immediately, and go back to listening. */
    private void stopSpeaking() {
        speech.stop();
    }

    /** The voice ended (or failed). */
    private void finishSpeaking() {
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

    /** She said what is blocked; this offers it once, unless he has said no twice. */
    private void offerPermission(String permission) {
        if (Permissions.granted(this, permission) || !Permissions.shouldAsk(this, permission)) return;
        ui.postDelayed(() -> askFor(permission, () -> { }), 900);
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
            android.util.Log.i("Nour", "no echo canceller: barge-in off, tap only");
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
                android.util.Log.i("Nour", "barge-in unavailable: " + reason);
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
        if (requestCode != REQ_PERMISSIONS) return;
        for (int i = 0; i < permissions.length && i < results.length; i++) {
            if (results[i] == PackageManager.PERMISSION_GRANTED) {
                Permissions.noteGranted(this, permissions[i]);
            } else {
                Permissions.noteRefusal(this, permissions[i]);
            }
        }
        askSpecialAccess();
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
        if (speech != null) speech.shutdown();
        super.onDestroy();
    }
}
