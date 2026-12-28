package com.wanis.app.asr;

import android.content.Context;
import android.content.Intent;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/**
 * The ear: Android's own recogniser, kept alive for the whole conversation.
 *
 * The recogniser ends its session at every final result, so something has to
 * start the next one. The naive version - start it again from inside the
 * callback - hot-loops: the service is torn down and asked to start again faster
 * than it can deliver a result, it answers ERROR_RECOGNIZER_BUSY and
 * ERROR_CLIENT in a tight cycle, the microphone indicator flaps, and no
 * transcript ever arrives. That was a real bug on a real phone, and this class is
 * built so it cannot happen again.
 *
 * Four rules, and every one of them exists because of that bug:
 *
 *  1. **One recogniser, created once, reused forever.** It is destroyed only in
 *     {@link #stop()}, never on a result and never on an error.
 *  2. **One guarded door for starting.** {@link #requestStart()} is the only
 *     place a session begins. A start while a session is live is dropped, and
 *     there is a minimum gap between the end of one and the start of the next.
 *  3. **Busy is "wait", not "restart".** ERROR_RECOGNIZER_BUSY and ERROR_CLIENT
 *     back off 500 ms, then 1 s, then 2 s, and are never counted as a session
 *     ending or shown to anyone.
 *  4. **Our own state decides what the screen shows**, not the engine's
 *     callbacks, so the microphone indicator stops flapping even when the
 *     service underneath is churning.
 *
 * What it is honest about: it recognises one utterance at a time, and on most
 * phones it has no Egyptian model, so it hears him imperfectly. That is why the
 * partials are kept and used when the final comes back empty.
 */
public class OnDeviceEngine implements SpeechEngine {

    /** Where the conversation is, from our side, whatever the engine is doing. */
    public enum Phase { IDLE, LISTENING, WAITING, THINKING, SPEAKING }

    /** The shortest gap between the end of one session and the start of the next. */
    private static final long MIN_GAP_MS = 320;
    /** Silence after her own voice before the microphone opens again: the tail guard. */
    private static final long SETTLE_AFTER_SPEECH_MS = 300;
    /** Busy backoff, in order, capped at the last value. */
    private static final long[] BUSY_BACKOFF_MS = {500, 1000, 2000};
    /**
     * Backoff for a session that ended with nothing heard, in order. A quiet room
     * is normal once; the same outcome six times in a row is a microphone that
     * somebody else is holding, or a recogniser that cannot answer, and restarting
     * at the minimum gap forever is the loop on the microphone indicator.
     */
    private static final long[] NOTHING_HEARD_BACKOFF_MS = {320, 800, 2000, 5000};
    /** Consecutive empty sessions before she stops trying and says so. */
    private static final int GIVE_UP_AFTER = 6;
    /**
     * A session that lasted at least this long ran for real: it was a quiet room,
     * not a broken ear. Only the short ones count towards giving up, so sitting in
     * silence never turns the microphone off.
     */
    private static final long SESSION_THAT_RAN_MS = 1500;
    /** Endpointing, chosen rather than inherited. */
    private static final int COMPLETE_SILENCE_MS = 900;
    private static final int POSSIBLY_COMPLETE_SILENCE_MS = 500;
    private static final int MINIMUM_LENGTH_MS = 1000;
    /** Below this the ear is guessing, and she should say what she heard. */
    public static final float UNSURE_CONFIDENCE = 0.30f;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private Context context;
    private SpeechRecognizer recognizer;      // created once, destroyed in stop()
    private Listener listener;
    private String languageTag = "ar-EG";

    private volatile boolean running;
    private volatile boolean speaking;        // she is talking: the mic is gated
    private volatile Phase phase = Phase.IDLE;

    /** True while a session is live. The single source of truth for "may I start?". */
    private boolean sessionLive;
    private long lastSessionEndedAt;
    private int busyBackoff;
    private boolean emitted;                  // this session already produced a final
    private String bestPartial;
    /** Sessions in a row that ended without a word. Reset the moment he speaks. */
    private int emptySessions;
    /** The last error, so the give-up message can say what actually went wrong. */
    private String lastFailure = "";
    /** When the current session began, to tell a quiet room from a dead ear. */
    private long sessionStartedAt;

    private final Runnable startRunnable = this::requestStart;

    /**
     * Android plays its own start and stop tone for the recogniser - the click he
     * hears every time the microphone opens. It is not ours and there is no API to
     * turn it off, so the streams it rides on are muted for exactly the window
     * between asking to listen and the engine being ready, then restored. The
     * original state is remembered, so a phone that was already muted stays muted
     * and a phone that was not is never left silent.
     */
    private AudioManager audio;
    private boolean systemMuted;
    private boolean musicMuted;
    private boolean systemWasMuted;
    private boolean musicWasMuted;

    // ------------------------------------------------------------------ public

    @Override
    public void start(Context ctx, Listener l) {
        this.context = ctx.getApplicationContext();
        this.listener = l;
        if (!isAvailable(ctx)) {
            l.onError("الجهاز مفيهوش خدمة استماع. اكتب في الإعدادات.");
            return;
        }
        running = true;
        ensureRecognizer();
        requestStart();
    }

    @Override
    public void stop() {
        running = false;
        ui.removeCallbacks(startRunnable);
        sessionLive = false;
        phase = Phase.IDLE;
        restoreTones();
        if (recognizer != null) {
            try {
                recognizer.cancel();
            } catch (RuntimeException ignored) {
                // already gone
            }
            try {
                recognizer.destroy();
            } catch (RuntimeException ignored) {
                // already gone
            }
            recognizer = null;
        }
    }

    @Override
    public void pushAudio(short[] pcm16, int length, int sampleRate) {
        // This engine owns the microphone itself; captured audio is not used.
    }

    @Override
    public boolean isAvailable(Context ctx) {
        return SpeechRecognizer.isRecognitionAvailable(ctx);
    }

    @Override
    public String describe() {
        return "استماع أندرويد، لغة " + languageTag + ": مجاني، وبيفهم مصري على قد حاله.";
    }

    /** False once she has given up on a microphone she cannot hear through. */
    public boolean isRunning() {
        return running;
    }

    /** The app's own view of the conversation, so the screen never flaps. */
    public Phase phase() {
        return phase;
    }

    /**
     * Called by the app around every utterance. True closes the microphone
     * outright; false reopens it after the tail guard, so she never hears herself.
     */
    public void setSpeaking(boolean value) {
        if (this.speaking == value) return;
        this.speaking = value;
        if (value) {
            ui.removeCallbacks(startRunnable);
            phase = Phase.SPEAKING;
            restoreTones();              // she is about to talk: never muted
            endSession();
        } else {
            phase = Phase.WAITING;
            scheduleStart(SETTLE_AFTER_SPEECH_MS);
        }
    }

    public void setLanguage(String tag) {
        this.languageTag = tag;
        if (!running) return;
        ui.post(() -> {
            endSession();
            scheduleStart(MIN_GAP_MS);
        });
    }

    /** The app is thinking: no listening, but the session is not "ended" for him. */
    public void setThinking(boolean value) {
        if (value) {
            phase = Phase.THINKING;
        } else if (!speaking) {
            phase = Phase.WAITING;
        }
    }

    // ------------------------------------------------------------- the one door

    /**
     * The only place a session begins. Dropped when one is already live, when she
     * is speaking, or when the gap since the last session ended is too short.
     */
    private void requestStart() {
        ui.removeCallbacks(startRunnable);
        if (!running || speaking || sessionLive) return;
        if (recognizer == null) return;

        long sinceEnd = System.currentTimeMillis() - lastSessionEndedAt;
        if (sinceEnd < MIN_GAP_MS) {
            ui.postDelayed(startRunnable, MIN_GAP_MS - sinceEnd);
            return;
        }

        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        // ar-EG, not ar: the Egyptian model is a different model on the phones
        // that have one, and asking for "ar" lands on MSA.
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, languageTag);
        intent.putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false);
        // The networked model is much better than the on-device one, and he has
        // data. Never prefer offline.
        intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, false);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        intent.putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS,
                COMPLETE_SILENCE_MS);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS,
                POSSIBLY_COMPLETE_SILENCE_MS);
        intent.putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS,
                MINIMUM_LENGTH_MS);
        intent.putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.getPackageName());

        bestPartial = null;
        emitted = false;
        sessionLive = true;
        sessionStartedAt = System.currentTimeMillis();
        phase = Phase.LISTENING;
        silenceTones();
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException refused) {
            sessionLive = false;
            lastSessionEndedAt = System.currentTimeMillis();
            restoreTones();
            backOff();
        }
    }

    /** Mute the tone streams for the moment the recogniser starts. */
    private void silenceTones() {
        if (audio == null) {
            audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        }
        if (audio == null) return;
        try {
            if (!systemMuted) {
                systemWasMuted = audio.isStreamMute(AudioManager.STREAM_SYSTEM);
                if (!systemWasMuted) {
                    audio.adjustStreamVolume(AudioManager.STREAM_SYSTEM,
                            AudioManager.ADJUST_MUTE, 0);
                    systemMuted = true;
                }
            }
            if (!musicMuted) {
                musicWasMuted = audio.isStreamMute(AudioManager.STREAM_MUSIC);
                if (!musicWasMuted) {
                    audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                            AudioManager.ADJUST_MUTE, 0);
                    musicMuted = true;
                }
            }
        } catch (RuntimeException ignored) {
            // A phone that refuses the mute simply keeps its tone; nothing breaks.
        }
    }

    /** Put the streams back exactly as they were. Safe to call at any time. */
    private void restoreTones() {
        if (audio == null) return;
        try {
            if (systemMuted) {
                audio.adjustStreamVolume(AudioManager.STREAM_SYSTEM,
                        AudioManager.ADJUST_UNMUTE, 0);
                systemMuted = false;
            }
            if (musicMuted) {
                audio.adjustStreamVolume(AudioManager.STREAM_MUSIC,
                        AudioManager.ADJUST_UNMUTE, 0);
                musicMuted = false;
            }
        } catch (RuntimeException ignored) {
            // nothing to restore
        }
    }

    private void scheduleStart(long delayMs) {
        ui.removeCallbacks(startRunnable);
        if (!running || speaking) return;
        ui.postDelayed(startRunnable, Math.max(delayMs, MIN_GAP_MS));
    }

    /** A session is over, whoever ended it. */
    private void endSession() {
        sessionLive = false;
        lastSessionEndedAt = System.currentTimeMillis();
        if (recognizer != null && !speaking) {
            try {
                recognizer.cancel();
            } catch (RuntimeException ignored) {
                // the session was already gone
            }
        }
    }

    /**
     * A session ended and no words came out of it. Wait longer each time, and after
     * a few in a row stop entirely and tell him, rather than flapping the
     * microphone open and closed for as long as the app is on screen.
     */
    private void nothingHeard() {
        if (System.currentTimeMillis() - sessionStartedAt >= SESSION_THAT_RAN_MS) {
            emptySessions = 0;             // it listened for a while: a quiet room
        } else {
            emptySessions++;               // it died at once: the ear is not working
        }
        if (emptySessions >= GIVE_UP_AFTER) {
            giveUp();
            return;
        }
        long wait = NOTHING_HEARD_BACKOFF_MS[
                Math.min(Math.max(emptySessions, 1) - 1, NOTHING_HEARD_BACKOFF_MS.length - 1)];
        scheduleStart(wait);
    }

    /** The service answered "busy" or "client error" again, not "nothing heard". */
    private void busyAgain() {
        emptySessions++;
        if (emptySessions >= GIVE_UP_AFTER) {
            giveUp();
            return;
        }
        backOff();
    }

    /** Stop asking. One message, once, and a tap starts a fresh engine. */
    private void giveUp() {
        running = false;
        ui.removeCallbacks(startRunnable);
        sessionLive = false;
        phase = Phase.IDLE;
        restoreTones();
        if (listener != null) {
            listener.onError("مش قادر أسمعك دلوقتي"
                    + (lastFailure.isEmpty() ? "" : ": " + lastFailure)
                    + ". دوس على الوش ونجرب تاني.");
        }
    }

    /** Busy is "wait", never "restart now". */
    private void backOff() {
        long wait = BUSY_BACKOFF_MS[Math.min(busyBackoff, BUSY_BACKOFF_MS.length - 1)];
        busyBackoff = Math.min(busyBackoff + 1, BUSY_BACKOFF_MS.length - 1);
        scheduleStart(wait);
    }

    private void ensureRecognizer() {
        if (recognizer != null) return;
        recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) {
                // The start tone has played by now: give the phone its sound back
                // before anything else can need it.
                restoreTones();
            }

            public void onBeginningOfSpeech() {
                busyBackoff = 0;               // it is working: forget the backoff
                emptySessions = 0;             // he is talking: the ear is not deaf
            }

            public void onRmsChanged(float v) { }

            public void onBufferReceived(byte[] b) { }

            public void onEndOfSpeech() {
                // Results follow within a few hundred milliseconds. Starting a new
                // session here would throw away the final that is on its way.
                phase = Phase.WAITING;
            }

            public void onEvent(int type, Bundle params) { }

            public void onPartialResults(Bundle partial) {
                if (speaking || emitted) return;
                ArrayList<String> texts = partial == null ? null
                        : partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (texts != null && !texts.isEmpty() && texts.get(0) != null
                        && (bestPartial == null || texts.get(0).length() > bestPartial.length())) {
                    bestPartial = texts.get(0);
                }
                emit(partial, false);
            }

            public void onResults(Bundle results) {
                if (speaking) return;
                endSession();
                busyBackoff = 0;
                if (emitted) {
                    nothingHeard();
                    return;
                }
                emitted = true;
                ArrayList<String> texts = results == null ? null
                        : results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                boolean empty = texts == null || texts.isEmpty()
                        || texts.get(0) == null || texts.get(0).trim().isEmpty();
                if (empty && bestPartial != null && listener != null) {
                    // The partials heard something and the final did not: use what
                    // there is, at zero confidence, instead of reporting a miss.
                    listener.onFinal(new Result(bestPartial, languageTag, 0f, true));
                } else {
                    emit(results, true);
                }
                if (emptySessions > 0) nothingHeard(); else scheduleStart(MIN_GAP_MS);
            }

            public void onError(int error) {
                if (speaking) return;
                android.util.Log.w("Nour", "recognizer error " + error);
                switch (error) {
                    case SpeechRecognizer.ERROR_RECOGNIZER_BUSY:
                    case SpeechRecognizer.ERROR_CLIENT:
                        // The service is not ready for us yet. Wait, do not fight it,
                        // and do not count this as the end of a session.
                        sessionLive = false;
                        lastSessionEndedAt = System.currentTimeMillis();
                        busyAgain();
                        return;
                    case SpeechRecognizer.ERROR_NO_MATCH:
                    case SpeechRecognizer.ERROR_SPEECH_TIMEOUT:
                        // A quiet room, or a finished utterance. Nothing to say - but
                        // if it keeps happening, nothingHeard() stops the restart.
                        endSession();
                        busyBackoff = 0;
                        nothingHeard();
                        return;
                    default:
                        endSession();
                        lastFailure = describeError(error);
                        nothingHeard();
                }
            }
        });
    }

    private void emit(Bundle bundle, boolean isFinal) {
        ArrayList<String> texts = bundle == null ? null
                : bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (texts == null || texts.isEmpty() || listener == null) return;
        float[] scores = bundle.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
        float confidence = scores != null && scores.length > 0 ? scores[0] : 0f;
        Result result = new Result(texts.get(0), languageTag, confidence, isFinal);
        if (isFinal) listener.onFinal(result); else listener.onPartial(result);
    }

    private static String describeError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO: return "مشكلة في المايك.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "المايك مش مسموح.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "الاستماع محتاج نت.";
            default: return "مقدرتش أسمع. هجرب تاني.";
        }
    }
}
