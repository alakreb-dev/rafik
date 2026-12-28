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
import com.wanis.app.brain.Chunker;
import com.wanis.app.brain.KeylessQuota;
import com.wanis.app.brain.ModelBrain;
import com.wanis.app.brain.ModelConfig;
import com.wanis.app.brain.Router;
import com.wanis.app.brain.RulesBrain;
import com.wanis.app.face.FaceView;
import com.wanis.app.memory.MemoryStore;
import com.wanis.app.permissions.Permissions;
import com.wanis.app.schedule.ReminderScheduler;
import com.wanis.app.schedule.ReminderStore;
import com.wanis.app.voice.LiveSession;
import com.wanis.app.voice.Speech;
import com.wanis.app.voicecheck.VoiceCheck;
import com.wanis.app.wake.WakeEnrollment;
import com.wanis.app.wake.WakePrefs;
import com.wanis.app.wake.WakeService;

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
    /** Rules now, a model later: both behind the same interface, both with memory. */
    private BrainEngine brain;
    private MemoryStore memories;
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
    /** The wake word's switch and its one-time key; null only before onCreate finishes. */
    private WakePrefs wakePrefs;
    /**
     * Asleep is the default: eyes closed, microphone held by the wake detector and
     * nothing else. She only wakes to her name, to a tap, or to something she was
     * told to do at a time - and she never speaks unprompted.
     */
    private boolean asleep = false;
    /**
     * The voice check: a convenience, not an identity. It gates the wake word and
     * nothing else, and when it is unsure she asks rather than ignores him.
     */
    private VoiceCheck voice;
    /** His five recordings of her name, and the switch that turns listening on. */
    private WakeEnrollment enrollment;
    /** His endpoint, and the rules underneath it. */
    private ModelConfig modelConfig;
    private ModelBrain model;
    /**
     * The continuous conversation: one microphone, one socket, no per-turn
     * session. When it is open the recogniser is not used at all.
     */
    private LiveSession live;
    private boolean liveReady;
    /** Set once the live model refuses, so the app does not retry every turn. */
    private boolean liveUnavailable;
    /** The free tier's allowance, counted on the phone so it can be read back. */
    private KeylessQuota quota;
    /** Which utterance the screen is answering, so a late model answer cannot hijack a new one. */
    private int turnToken = 0;
    /** True for a conversation started by a voice that is not the enrolled one. */
    private boolean strangerSession = false;
    private static final long SLEEP_AFTER_SILENCE_MS = 15000;
    private final Runnable sleepRunnable = this::goToSleep;

    private static final long DEDUPE_WINDOW_MS = 3000;
    /** Quiet time after the voice stops before a new turn can start. */
    private static final long SETTLE_AFTER_SPEECH_MS = 500;

    /** One code for the whole batch, and for anything asked later. */
    private static final int REQ_PERMISSIONS = 41;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        memories = new MemoryStore(this);
        modelConfig = new ModelConfig(this);
        quota = new KeylessQuota(modelConfig.quotaStore());
        applyModelConfigFromIntent();
        // Her real brain is his model, with the rules behind it: if his server is
        // down, slow or refuses, she still answers in the same voice.
        model = new ModelBrain(chain(), memories, new RulesBrain(memories), quota);
        brain = model;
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

        // The wake word is off until he turns it on: a microphone that is always
        // open is his decision, not a default.
        wakePrefs = new WakePrefs(this);
        voice = new VoiceCheck(this);
        enrollment = new WakeEnrollment(this);
        // No mic affordance on the face: nothing that opens and closes, nothing to
        // tap about listening. The wake word is set up once and then it is hers.
        if (wakePrefs.enabled()) startWakeService();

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
        face.setOnClickListener(v -> {
            // A tap wakes her in every state, exactly like her name: the sleep
            // model must never be able to trap him.
            if (asleep || face.getFaceState() == FaceView.State.ASLEEP) {
                wakeUp();
                return;
            }
            stopSpeaking();
            // A tap is also the way back from an ear that gave up: a fresh engine
            // replaces the one that stopped trying.
            if (engine instanceof OnDeviceEngine && !((OnDeviceEngine) engine).isRunning()) {
                engine.stop();
                engine = null;
                beginHearing();
            }
        });

        askEverything();
        maybeEnrolWakeWord();
        if (getIntent() != null && getIntent().getBooleanExtra("woken", false)) {
            getIntent().removeExtra("woken");
            face.setFaceState(FaceView.State.ASLEEP);
            asleep = true;
            wakeUp();
        } else {
            settleToSleep();
        }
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
        // The other direction of the same rule: the live session must let go of
        // the microphone before the recogniser asks for it.
        stopLive();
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
        resetSleepTimer();
        ui.post(() -> face.setFaceState(FaceView.State.THINKING));
    }

    @Override
    public void onFinal(SpeechEngine.Result result) {
        final String heard = result.text == null ? "" : result.text.trim();
        if (heard.isEmpty()) return;
        resetSleepTimer();
        // What the recogniser actually returned. The only way to tune the opening
        // phrase against a recogniser with no Egyptian model: logcat, never screen.
        android.util.Log.i("Nour", "heard: " + heard);
        // The recogniser is pinned to ar-EG. It sometimes reports back a shorter
        // tag ("ar") or another Arabic locale; adopting that would quietly move
        // her to MSA, so only a different *language* is worth following.
        if (result.languageTag != null && !result.languageTag.startsWith("ar")) {
            language = result.languageTag;
            speech.setLanguage(language);
        }

        // One utterance must produce exactly one reply.
        if (busy) return;
        if (isOurOwnVoice(heard)) return;
        if (isRepeatOfLast(heard)) return;

        busy = true;
        final int turn = ++turnToken;
        lastHeardKey = key(heard);
        lastHeardAt = System.currentTimeMillis();

        ui.post(() -> {
            face.setFaceState(FaceView.State.THINKING);
            if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setThinking(true);
            // A command is a different request from a question: it goes to the
            // phone first, and only what is not a command reaches the brain.
            Actions.Outcome acted = Actions.act(this, heard);
            if (acted != null) {
                face.setFaceState(expressionFor(acted.expression));
                speak(acted.spoken);
                if (acted.permission != null) offerPermission(acted.permission);
                return;
            }
            // A real question goes down the streaming path: she starts speaking
            // while the model is still writing. Everything else is answered here.
            if (model != null && model.configured()
                    && Router.needsModel(RulesBrain.normalize(heard))) {
                answerStreaming(heard, turn);
                return;
            }
            // The brain may be waiting on his server: run it off the UI thread so
            // the face keeps breathing and the screen never freezes.
            new Thread(() -> {
                BrainEngine.Reply answer;
                try {
                    answer = brain.reply(heard);
                } catch (RuntimeException e) {
                    // A brain that throws must still leave one clean sentence.
                    android.util.Log.w("Nour", "brain failed: " + e);
                    answer = new BrainEngine.Reply("حصلت مشكلة عندي. قول تاني.", "confused");
                }
                final BrainEngine.Reply reply = answer;
                ui.post(() -> deliver(reply, turn, heard));
            }, "nour-brain").start();
        });
    }

    /**
     * The live path: tokens in, speech out, at the same time.
     *
     * The first speakable chunk starts synthesis immediately; later chunks queue
     * behind it while the model is still writing. If nothing arrives within two
     * seconds she answers from the rules instead of sitting silent, and if the
     * stream fails she falls back the same way - no line ever announces it.
     */
    private void answerStreaming(final String heard, final int turn) {
        final Chunker chunker = new Chunker();
        final long startedAt = System.currentTimeMillis();
        final boolean[] spoke = {false};
        final boolean[] gaveUp = {false};
        final String style = styleFor("neutral");
        face.setFaceState(FaceView.State.THINKING);
        if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setThinking(true);

        final Runnable giveUp = () -> {
            if (gaveUp[0] || spoke[0] || turn != turnToken) return;
            gaveUp[0] = true;
            speech.abortLive();
            BrainEngine.Reply plain = model == null ? null : model.fallbackReply(heard);
            String line = plain == null || plain.text == null || plain.text.trim().isEmpty()
                    ? "معلش، مش وصلني. قولي تاني." : plain.text;
            face.setFaceState(expressionFor(plain == null ? "neutral" : plain.expression));
            speak(line);
        };
        ui.postDelayed(giveUp, 2000);

        model.stream(heard, new ModelBrain.StreamSink() {
            @Override
            public void onDelta(String text) {
                if (gaveUp[0]) return;
                String chunk = chunker.push(text);
                if (chunk == null) return;
                ui.post(() -> {
                    if (gaveUp[0] || turn != turnToken) return;
                    if (!spoke[0]) {
                        spoke[0] = true;
                        ui.removeCallbacks(giveUp);
                        if (engine instanceof OnDeviceEngine) {
                            ((OnDeviceEngine) engine).setThinking(false);
                        }
                        if (!speech.beginLive(style)) {
                            speech.pushLive(chunker.pending());
                        }
                        android.util.Log.i("Nour", "live: first chunk "
                                + (System.currentTimeMillis() - startedAt) + " ms after he stopped");
                    }
                    speech.pushLive(chunk);
                });
            }

            @Override
            public void onDone(String full) {
                String tail = chunker.flush();
                ui.post(() -> {
                    if (gaveUp[0] || turn != turnToken) return;
                    ui.removeCallbacks(giveUp);
                    if (!spoke[0]) {
                        // A very short reply never crossed the chunk threshold.
                        spoke[0] = true;
                        if (engine instanceof OnDeviceEngine) {
                            ((OnDeviceEngine) engine).setThinking(false);
                        }
                        face.setFaceState(expressionFor("neutral"));
                        speak(full);
                        return;
                    }
                    if (tail != null) speech.pushLive(tail);
                    speech.endLive();
                    android.util.Log.i("Nour", "live: whole reply in "
                            + (System.currentTimeMillis() - startedAt) + " ms");
                });
            }

            @Override
            public void onError(String why) {
                android.util.Log.w("Nour", "live stream failed: " + why);
                ui.post(giveUp);
            }
        });
    }

    /** Everything that happens once there is an answer: reminder, face, voice. */
    private void deliver(BrainEngine.Reply incoming, int turn, String heard) {
        BrainEngine.Reply reply = incoming;
            if (reply == null || reply.text == null || reply.text.trim().isEmpty()) {
                reply = new BrainEngine.Reply("مش فاهماك. قولي تاني.", "confused");
            }
            if (reply.reminderAt > 0) {
                String id = "r" + System.currentTimeMillis();
                ReminderStore.Reminder record = store.add(id, reply.reminderText, reply.text, reply.reminderAt);
                // What he asked her to remember is part of what she remembers.
                memories.remember("reminder:" + id, reply.reminderText == null
                        ? reply.text : reply.reminderText, heard);
                ReminderScheduler.Result scheduled = scheduler.schedule(record);
                if (scheduled == ReminderScheduler.Result.NEEDS_EXACT_ALARM_PERMISSION) {
                    showError("هفضل فاكرة التذكير، بس من غير إذن المنبهات ممكن يتأخر. "
                            + "افتحه من إعدادات التطبيق.");
                } else if (scheduled == ReminderScheduler.Result.NEEDS_NOTIFICATIONS) {
                    showError("التذكير اتسجل، بس من غير إشعارات مش هتشوفه.");
                }
            }
            // When she did not understand, she says what she heard. That is the
            // only way he can tell a deaf ear from a slow brain - and the only
            // honest thing to say instead of a greeting.
            if (model != null) {
                android.util.Log.i("Nour", "brain route: " + model.lastRoute()
                        + (model.lastFailure().isEmpty() ? "" : " | " + model.lastFailure()));
            }
            String spoken = reply.text;
            if ("confused".equals(reply.expression) && !heard.isEmpty()) {
                spoken = "سمعت «" + heard + "»، مش فاهمها. قول تاني.";
            }
            if (engine instanceof OnDeviceEngine) ((OnDeviceEngine) engine).setThinking(false);
            // The face changes at the reply beat and holds through the spoken
            // response: the expression is tied to what he said, not to a drift.
            face.setFaceState(expressionFor(reply.expression));
            speak(spoken, reply.parts, styleFor(reply.expression));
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
            resetSleepTimer();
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

    /**
     * The chain, strongest first: his deployment when a key is configured, his own
     * engine when there is one, a keyless endpoint when one is configured, and the
     * rules underneath all of them. Only usable entries are added, so an unset
     * provider costs nothing.
     */
    private java.util.List<ModelBrain.Provider> chain() {
        java.util.List<ModelBrain.Provider> chain = new java.util.ArrayList<>();
        // His chain, in his order. Gemini first, because a build-time key is the
        // only credential that can actually answer today; an empty key simply
        // skips to the next provider instead of failing.
        String key = modelConfig.key();
        if (!key.isEmpty()) {
            chain.add(new ModelBrain.Provider("gemini", ModelConfig.GEMINI_URL, key,
                    ModelConfig.GEMINI_MODEL, 250));
        }
        if (modelConfig.engineUrl().startsWith("http")) {
            chain.add(new ModelBrain.Provider("engine", modelConfig.engineUrl(),
                    modelConfig.engineToken(), modelConfig.model(), 250));
        }
        if (modelConfig.freeUrl().startsWith("http")) {
            chain.add(new ModelBrain.Provider("free", modelConfig.freeUrl(), "",
                    modelConfig.freeModel(), 150));
        }
        StringBuilder names = new StringBuilder();
        for (ModelBrain.Provider provider : chain) {
            if (names.length() > 0) names.append(" > ");
            names.append(provider.name);
        }
        android.util.Log.i("Nour", "brain chain: "
                + (names.length() == 0 ? "rules only" : names.toString())
                + " | keyless tier: " + (quota == null ? "?" : quota.describe()));
        return chain;
    }

    /**
     * The endpoint and its key arrive at runtime and nowhere else: an APK on a
     * public release page cannot carry either. The extra is removed as soon as it
     * is stored, so nothing can read it back out of the intent later.
     */
    private boolean applyModelConfigFromIntent() {
        Intent intent = getIntent();
        if (intent == null) return false;
        // `--es quota true` reads the free tier's count back on screen: the answer
        // to "why is she answering simply" should be a number, not a shrug.
        if (intent.getBooleanExtra("quota", false)) {
            intent.removeExtra("quota");
            if (quota != null) ui.post(() -> showError(quota.describe()));
        }
        if (intent.hasExtra("wakeSensitivity")) {
            int level = intent.getIntExtra("wakeSensitivity", 1);
            intent.removeExtra("wakeSensitivity");
            wakePrefs.setSensitivity(level);
            if (wakePrefs.enabled()) {
                stopWakeService();
                startWakeService();
            }
        }
        if (intent.getBooleanExtra("enrolWake", false)) {
            intent.removeExtra("enrolWake");
            ui.postDelayed(this::enrollVoice, 300);
        }
        if (intent.getBooleanExtra("freeOff", false)) {
            intent.removeExtra("freeOff");
            modelConfig.setFreeOff(true);
        }
        String url = intent.getStringExtra("modelUrl");
        String key = intent.getStringExtra("modelKey");
        boolean stored = false;
        if (url != null && !url.trim().isEmpty()) {
            modelConfig.setUrl(url.trim());
            intent.removeExtra("modelUrl");
            stored = true;
        }
        if (key != null && !key.trim().isEmpty()) {
            modelConfig.setKey(key.trim());
            intent.removeExtra("modelKey");
            stored = true;
        }
        String engine = intent.getStringExtra("engineUrl");
        if (engine != null && !engine.trim().isEmpty()) {
            modelConfig.setEngineUrl(engine.trim());
            intent.removeExtra("engineUrl");
            stored = true;
        }
        String free = intent.getStringExtra("freeUrl");
        if (free != null && !free.trim().isEmpty()) {
            modelConfig.setFreeUrl(free.trim());
            intent.removeExtra("freeUrl");
            String freeModel = intent.getStringExtra("freeModel");
            if (freeModel != null && !freeModel.trim().isEmpty()) {
                modelConfig.setFreeModel(freeModel.trim());
                intent.removeExtra("freeModel");
            }
            stored = true;
        }
        return stored;
    }

    // ------------------------------------------------------------------ sleep

    /**
     * Asleep is the default state, inside the app and outside it. Asleep means the
     * eyes are closed, the face breathes, the recogniser is stopped, and the only
     * thing holding the microphone is the wake detector.
     */
    private void goToSleep() {
        ui.removeCallbacks(sleepRunnable);
        if (asleep) return;
        asleep = true;
        busy = false;
        if (speaking) speech.stop();
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        stopLive();
        face.setFaceState(FaceView.State.ASLEEP);
        if (strangerSession) {
            // The conversation is over; what she remembers about him comes back.
            strangerSession = false;
            brain = new RulesBrain(memories);
        }
        resumeDetector();
    }

    /**
     * Opens the live conversation. Returns true when it is being used, in which
     * case the recogniser and the voice pipeline are not started at all: the
     * microphone is opened once and the server does the listening.
     */
    private boolean startLive() {
        if (liveReady) return true;
        if (liveUnavailable || modelConfig == null || modelConfig.key().isEmpty()) {
            return false;
        }
        live = new LiveSession(this, modelConfig.key(),
                com.wanis.app.brain.Persona.SYSTEM_PROMPT, new LiveSession.Listener() {
            @Override
            public void onReady() {
                liveReady = true;
                ui.post(() -> face.setFaceState(FaceView.State.LISTENING));
                android.util.Log.i("Nour", "live: session open, microphone held open");
            }

            @Override
            public void onHeard(String text) {
                android.util.Log.i("Nour", "live heard: " + text);
                ui.post(MainActivity.this::resetSleepTimer);
            }

            @Override
            public void onSaying(String text) {
                android.util.Log.i("Nour", "live says: " + text);
                ui.post(() -> face.setFaceState(FaceView.State.SPEAKING));
            }

            @Override
            public void onLevel(float level) {
                ui.post(() -> face.setMouth(level));
            }

            @Override
            public void onInterrupted() {
                ui.post(() -> {
                    face.setMouth(0);
                    face.setFaceState(FaceView.State.LISTENING);
                });
            }

            @Override
            public void onClosed(String why) {
                android.util.Log.w("Nour", "live closed: " + why);
                liveReady = false;
                live = null;
                liveUnavailable = true;
                ui.post(() -> {
                    face.setMouth(0);
                    if (!asleep) {
                        face.setFaceState(FaceView.State.LISTENING);
                        beginHearing();      // the honest fallback, not silence
                    }
                });
            }
        });
        if (!live.open()) {
            live = null;
            liveUnavailable = true;
            return false;
        }
        // If the setup never completes, fall back rather than sit silent.
        ui.postDelayed(() -> {
            if (live != null && !liveReady) {
                live.close();
                live = null;
                liveUnavailable = true;
                if (!asleep) beginHearing();
            }
        }, 5000);
        return true;
    }

    private void stopLive() {
        liveReady = false;
        if (live != null) {
            live.close();
            live = null;
        }
    }

    /** Name heard, or a tap: wake, say one word, then listen. */
    private void wakeUp() {
        ui.removeCallbacks(sleepRunnable);
        boolean wasAsleep = asleep || face.getFaceState() == FaceView.State.ASLEEP;
        asleep = false;
        pauseDetector();          // nothing else may hold the microphone from here
        // The recogniser is the other owner of the microphone. It lets go before
        // the live session opens, or the two of them starve each other: the
        // recogniser gets no audio, ends its session instantly and restarts, which
        // is the open-close-open-close loop on the microphone indicator.
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        face.setFaceState(FaceView.State.WAKING);
        if (startLive()) {
            // One session, opened once: the server listens, answers and stops
            // herself when he talks over her.
            face.setFaceState(FaceView.State.LISTENING);
            resetSleepTimer();
            return;
        }
        if (!wasAsleep) {
            beginHearing();
            resetSleepTimer();
            return;
        }
        if (voice != null && voice.hasProfile()) {
            // The gate listens for a moment to the voice that just said her name.
            // It is a convenience: it can be imitated, and it never claims to know
            // who anyone is.
            new Thread(() -> {
                short[] heard = voice.record(900);
                VoiceCheck.Gate gate = voice.gate(heard);
                ui.post(() -> greet(gate));
            }, "nour-voice-gate").start();
        } else {
            greet(VoiceCheck.Gate.NO_PROFILE);
        }
    }

    /** One word, then listening - unless the voice was not his, and then a question. */
    private void greet(VoiceCheck.Gate gate) {
        strangerSession = gate == VoiceCheck.Gate.ASK_WHO;
        if (strangerSession) {
            // Failing open, deliberately: she does not ignore him and she does not
            // lock. She just does not use what she remembers about him.
            brain = new RulesBrain();
            speech.speak("مين معايا؟");
        } else {
            speech.speak("نعم؟");
        }
        beginHearing();
        resetSleepTimer();
    }

    /**
     * Silence puts her back to sleep, so she never stands awake waiting for
     * someone who walked away. Only when the wake word can actually bring her
     * back: otherwise sleeping would be a dead screen.
     */
    private void resetSleepTimer() {
        ui.removeCallbacks(sleepRunnable);
        if (asleep || !detectorUsable()) return;
        ui.postDelayed(sleepRunnable, SLEEP_AFTER_SILENCE_MS);
    }

    private void settleToSleep() {
        if (detectorUsable()) {
            face.setFaceState(FaceView.State.ASLEEP);
            asleep = true;
            resumeDetector();
        } else {
            // No wake word yet (no key, or switched off): sleeping would leave him
            // with a face that cannot hear him. So she stays awake and listens,
            // and the switch in the corner says why.
            face.setFaceState(FaceView.State.LISTENING);
            asleep = false;
            if (Permissions.granted(this, Permissions.RECORD_AUDIO)) beginHearing();
        }
    }

    private boolean detectorUsable() {
        return wakePrefs != null && wakePrefs.enabled()
                && enrollment != null && enrollment.enrolled();
    }

    private void pauseDetector() {
        if (wakePrefs == null || !wakePrefs.enabled()) return;
        try {
            startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_PAUSE));
        } catch (Throwable ignored) {
            // The detector stops itself when the phrase fires; nothing is lost.
        }
    }

    private void resumeDetector() {
        if (!detectorUsable()) return;
        try {
            startService(new Intent(this, WakeService.class).setAction(WakeService.ACTION_RESUME));
        } catch (Throwable ignored) {
            // MIUI can refuse a background service start; the service's own
            // timeout brings the detector back.
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        if (intent != null && intent.getBooleanExtra("woken", false)) {
            intent.removeExtra("woken");
            wakeUp();
        }
    }

    // ------------------------------------------------------------- wake word

    /**
     * Five recordings of her name, with what she heard shown after each one, then
     * the switch turns itself on. During enrollment nothing else holds the mic.
     */
    private void enrollVoice() {
        final TextView prompt = new TextView(this);
        prompt.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        prompt.setTextColor(0xFFFFE0B2);
        prompt.setGravity(Gravity.CENTER);
        prompt.setBackgroundColor(0xE6000000);
        ((ViewGroup) face.getParent()).addView(prompt, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        pauseDetector();
        if (engine != null) {
            engine.stop();
            engine = null;
        }
        final java.util.List<short[]> samples = new java.util.ArrayList<>();
        enrollStep(prompt, samples, 0);
    }

    private void enrollStep(final TextView prompt,
                            final java.util.List<short[]> samples, final int round) {
        if (round >= WakeEnrollment.SAMPLES) {
            boolean saved = enrollment.save(samples);
            ((ViewGroup) prompt.getParent()).removeView(prompt);
            if (saved) {
                wakePrefs.setEnabled(true);
                startWakeService();
                showError("اتسجلت. هسمع اسمي منك دلوقتي. جرب تقوله وأنا ساكتة.");
            } else {
                showError("مسمعتش اسمي واضح في التسجيلات. جرب تاني في مكان هادي.");
            }
            if (!asleep) beginHearing();
            return;
        }
        prompt.setText("قول «يا نور» (" + (round + 1) + "/" + WakeEnrollment.SAMPLES + ")");
        ui.postDelayed(() -> new Thread(() -> {
            short[] pcm = enrollment.record();
            WakeEnrollment.Sample heard = enrollment.describe(pcm);
            ui.post(() -> {
                if (heard.heard) samples.add(pcm);
                prompt.setText((heard.heard ? heard.describe() : "مسمعتش، تاني")
                        + "\nقول «يا نور» (" + (round + 2) + "/" + WakeEnrollment.SAMPLES + ")");
                ui.postDelayed(() -> enrollStep(prompt, samples, round + 1), 450);
            });
        }, "nour-enroll").start(), 700);
    }

    /**
     * The one-time setup, and the only moment anything about the microphone is on
     * screen: she asks for her name five times, then never mentions it again.
     * After that the wake word is simply on - there is no switch to find.
     */
    private void maybeEnrolWakeWord() {
        if (enrollment == null || enrollment.enrolled()) {
            if (wakePrefs != null && enrollment != null && enrollment.enrolled()) {
                wakePrefs.setEnabled(true);
                startWakeService();
            }
            return;
        }
        if (!Permissions.granted(this, Permissions.RECORD_AUDIO)) return;
        if (getIntent() != null && getIntent().getBooleanExtra("noEnrol", false)) return;
        ui.postDelayed(this::enrollVoice, 1500);
    }

    private void startWakeService() {
        Intent intent = new Intent(this, WakeService.class).setAction(WakeService.ACTION_START);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(intent);
        else startService(intent);
    }

    private void stopWakeService() {
        Intent intent = new Intent(this, WakeService.class).setAction(WakeService.ACTION_STOP);
        try {
            startService(intent);
        } catch (Throwable ignored) {
            wakePrefs.setEnabled(false);
        }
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
    protected void onResume() {
        super.onResume();
        // Awake on screen: the recogniser owns the microphone. Asleep on screen:
        // the detector does. Never two owners.
        if (asleep) resumeDetector(); else { pauseDetector(); resetSleepTimer(); }
    }

    @Override
    protected void onPause() {
        // Leaving the screen stops the voice; the turn unlocks so coming back
        // does not leave it permanently deaf.
        if (speaking) stopSpeaking();
        stopLive();
        // Leaving the screen puts her to sleep, which hands the microphone back
        // to the wake detector in one move rather than leaving a recogniser
        // running in the background.
        if (!asleep) goToSleep();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        stopLive();
        stopBargeIn();
        if (engine != null) engine.stop();
        if (speech != null) speech.shutdown();
        super.onDestroy();
    }
}
