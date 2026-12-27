package com.nexus.companion.asr;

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
 * What it is honest about:
 *  - it recognises one utterance at a time, so this restarts it in a loop, and
 *    there is a short gap between utterances where the first word can be lost;
 *  - it does not detect the language, so the language tag is the one configured
 *    (ar-EG by default) - it is a setting, not a detection;
 *  - on most phones it has no Egyptian model, so it will hear him badly.
 *
 * It exists so the app is whole with no key and no account. The streaming engine
 * goes behind the same interface when he decides to pay for it.
 */
public class OnDeviceEngine implements SpeechEngine {

    private static final long RESTART_DELAY_MS = 250;

    private final Handler ui = new Handler(Looper.getMainLooper());
    private SpeechRecognizer recognizer;
    private Listener listener;
    private String languageTag = "ar-EG";
    private volatile boolean running;
    private Context context;

    private final Runnable restart = () -> {
        if (running) startListening();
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
        ui.post(() -> {
            recognizer = SpeechRecognizer.createSpeechRecognizer(context);
            recognizer.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle b) { }
                public void onBeginningOfSpeech() {
                    if (listener != null) listener.onSpeechStarted();
                }
                public void onRmsChanged(float v) { }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() { }
                public void onEvent(int type, Bundle params) { }
                public void onPartialResults(Bundle partial) { emit(partial, false); }

                public void onResults(Bundle results) {
                    emit(results, true);
                    ui.postDelayed(restart, RESTART_DELAY_MS);
                }

                public void onError(int error) {
                    if (error == SpeechRecognizer.ERROR_NO_MATCH
                            || error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT) {
                        ui.postDelayed(restart, RESTART_DELAY_MS);
                        return;
                    }
                    if (listener != null) listener.onError(describeError(error));
                    if (running) ui.postDelayed(restart, 800);
                }
            });
            startListening();
        });
    }

    private void startListening() {
        if (!running || recognizer == null) return;
        Intent intent = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL,
                RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        intent.putExtra(RecognizerIntent.EXTRA_LANGUAGE, languageTag);
        intent.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        try {
            recognizer.startListening(intent);
        } catch (RuntimeException e) {
            if (listener != null) listener.onError("الاستماع وقف. هجرب تاني.");
            ui.postDelayed(restart, 1500);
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

    public void setLanguage(String tag) {
        this.languageTag = tag;
        ui.post(() -> { if (running) { stopRecognizer(); startListening(); } });
    }

    private void stopRecognizer() {
        if (recognizer != null) {
            try { recognizer.cancel(); } catch (RuntimeException ignored) { }
            recognizer.destroy();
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
        return "على الجهاز: مجاني، من غير نت، وبيفهم مصري ضعيف.";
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
