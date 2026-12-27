package com.wanis.app.asr;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;

import java.util.ArrayList;

/**
 * The free engine: Android's own recogniser, looped so it keeps listening.
 *
 * The rule this class is built around, after 0.3.0 cut its own first word: the
 * recogniser cannot tell the phone's own speaker from him. It has no echo
 * cancellation we can trust, its RMS scale differs per device, and it will hand
 * back the tail of our own reply as a finished utterance. So while the app is
 * talking this engine is not listening at all: the recogniser is cancelled and
 * destroyed, and a fresh one is created only after the voice has been silent
 * for a moment. That is the only form of "do not cut yourself off" that does
 * not rest on a threshold guessed on a phone I cannot test.
 *
 * What it is honest about:
 *  - it recognises one utterance at a time, so this restarts it in a loop, and
 *    there is a short gap between utterances where the first word can be lost;
 *  - it does not detect the language, so the language tag is the one configured
 *    (ar-EG by default) - it is a setting, not a detection;
 *  - on most phones it has no Egyptian model, so it will hear him badly.
 */
public class OnDeviceEngine implements SpeechEngine {

    /** Only used when an immediate restart is refused; the normal path is zero wait. */
    private static final long RESTART_DELAY_MS = 120;
    /**
     * Endpointing, chosen rather than inherited. The defaults cut him off in the
     * middle of a sentence on this phone, and the second number is what decides
     * how long a pause counts as "finished".
     */
    private static final int COMPLETE_SILENCE_MS = 900;
    private static final int POSSIBLY_COMPLETE_SILENCE_MS = 500;
    private static final int MINIMUM_LENGTH_MS = 1000;
    /** Below this the ear is guessing, and she should say what she heard. */
    public static final float UNSURE_CONFIDENCE = 0.30f;
    /** Silence required after her voice ends before the mic opens again: the tail guard. */
    private static final long SETTLE_AFTER_SPEECH_MS = 300;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private Listener listener;
    private String languageTag = "ar-EG";
    private volatile boolean running;
    private volatile boolean speaking;     // the app is talking: the mic is closed
    private boolean listening;             // a startListening() is in flight
    private boolean emitted;               // this session already gave its final
    /** The best thing the partials produced, in case the final comes back empty. */
    private String bestPartial;
    private Context context;

    private final Runnable restart = () -> {
        if (running && !speaking) startListening();
    };

    @Override
    public void start(Context ctx, Listener l) {
        this.context = ctx.getApplicationContext();
        this.listener = l;
        if (!isAvailable(ctx)) {
            l.onError("الجهاز مفيهوش خدمة استماع. اكتب في الإعدادات.");
            return;
        }
        running = true;
        ui.post(this::startListening);
    }

    /** One recogniser, created on the main thread, rebuilt after every reply. */
    private void ensureRecognizer() {
        if (recognizer != null) return;
        recognizer = SpeechRecognizer.createSpeechRecognizer(context);
        recognizer.setRecognitionListener(new RecognitionListener() {
            public void onReadyForSpeech(Bundle b) { }

            /** No barge-in from here: the mic is closed while the app talks. */
            public void onBeginningOfSpeech() { }

            public void onRmsChanged(float v) { }

            public void onBufferReceived(byte[] b) { }

            public void onEndOfSpeech() { }

            public void onEvent(int type, Bundle params) { }

            public void onPartialResults(Bundle partial) {
                if (speaking || emitted) return;
                ArrayList<String> texts = partial == null ? null
                        : partial.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                if (texts != null && !texts.isEmpty()
                        && (bestPartial == null || texts.get(0).length() > bestPartial.length())) {
                    bestPartial = texts.get(0);
                }
                emit(partial, false);
            }

            public void onResults(Bundle results) {
                listening = false;
                if (speaking) return;              // should not happen; belt and braces
                // The session ends at every final result. Start the next one before
                // anything else, so the gap where his speech is lost is as close to
                // zero as the API allows. This is the difference between a
                // walkie-talkie and a conversation.
                restartNow();
                if (emitted) return;
                emitted = true;                    // one session, one final, one reply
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
            }

            public void onError(int error) {
                listening = false;
                if (speaking) return;
                // These are the ordinary sounds of a looping recogniser - a
                // quiet room, a cancelled session, a busy service - and must
                // never reach the screen as an error.
                // A quiet room, a finished utterance, a busy service: these are the
                // ordinary sounds of a looping recogniser, and the conversation
                // continues without a word about them.
                if (error == SpeechRecognizer.ERROR_NO_MATCH
                        || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        || error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                        || error == SpeechRecognizer.ERROR_CLIENT) {
                    restartNow();
                    return;
                }
                if (listener != null) listener.onError(describeError(error));
                restartNow();
            }
        });
    }

    private void startListening() {
        if (!running || speaking || listening) return;
        ensureRecognizer();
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
        listening = true;
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            listening = false;
            if (listener != null) listener.onError("الاستماع وقف. هجرب تاني.");
            ui.postDelayed(restart, 1500);
        }
    }

    /**
     * The next session, started here and now. Called from inside the recogniser's
     * own callbacks on the main thread; if the service is not ready for it yet,
     * the short fallback timer picks it up rather than losing the turn.
     */
    private void restartNow() {
        ui.removeCallbacks(restart);
        if (!running || speaking) return;
        listening = false;
        try {
            startListening();
        } catch (RuntimeException busy) {
            ui.postDelayed(restart, RESTART_DELAY_MS);
        }
    }

    private void emit(Bundle bundle, boolean isFinal) {
        ArrayList<String> texts = bundle.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
        if (texts == null || texts.isEmpty() || listener == null) return;
        float[] scores = bundle.getFloatArray(SpeechRecognizer.CONFIDENCE_SCORES);
        float confidence = scores != null && scores.length > 0 ? scores[0] : 0f;
        Result result = new Result(texts.get(0), languageTag, confidence, isFinal);
        if (isFinal) listener.onFinal(result); else listener.onPartial(result);
    }

    /**
     * Called by the app around every utterance. True closes the mic outright -
     * the recogniser is destroyed, not merely ignored - and false reopens it
     * only after the speaker has been quiet long enough that its tail cannot be
     * transcribed as something he said.
     */
    public void setSpeaking(boolean value) {
        if (this.speaking == value) return;
        this.speaking = value;
        if (value) {
            ui.post(() -> {
                ui.removeCallbacks(restart);
                listening = false;
                stopRecognizer();
            });
        } else {
            ui.postDelayed(restart, SETTLE_AFTER_SPEECH_MS);
        }
    }

    public void setLanguage(String tag) {
        this.languageTag = tag;
        ui.post(() -> {
            if (!running) return;
            stopRecognizer();
            listening = false;
            if (!speaking) startListening();
        });
    }

    private void stopRecognizer() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (RuntimeException ignored) { }
            try { recognizer.destroy(); } catch (RuntimeException ignored) { }
            recognizer = null;
        }
    }

    @Override
    public void stop() {
        running = false;
        ui.removeCallbacks(restart);
        ui.post(this::stopRecognizer);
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

    private static String describeError(int error) {
        switch (error) {
            case SpeechRecognizer.ERROR_AUDIO: return "مشكلة في المايك.";
            case SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS: return "المايك مش مسموح.";
            case SpeechRecognizer.ERROR_NETWORK:
            case SpeechRecognizer.ERROR_NETWORK_TIMEOUT: return "الاستماع محتاج نت.";
            case SpeechRecognizer.ERROR_RECOGNIZER_BUSY: return "الاستماع مشغول، هجرب تاني.";
            default: return "مقدرتش أسمع. هجرب تاني.";
        }
    }
}
