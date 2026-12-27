package com.nexus.companion.asr;

import android.content.Context;
import android.os.Build;
import android.speech.SpeechRecognizer;

import java.util.List;
import java.util.Locale;

/**
 * The seam: "hear this audio, give me the text and the language it was".
 *
 * Two implementations, chosen at runtime from settings, so switching later is a
 * preference rather than a rewrite:
 *
 *   OnDeviceEngine   - free, offline, one utterance at a time, and on most
 *                      phones it has no Egyptian model at all.
 *   StreamingEngine  - a paid cloud recogniser that reports the language it
 *                      heard; needs a key, costs roughly $0.29-0.30 per hour of
 *                      audio, and is the only route that satisfies "detect his
 *                      dialect, answer in it".
 *
 * Neither is wired to a service yet, and nothing here has been run on a phone.
 */
public interface SpeechEngine {

    /** A finished utterance: what was said, and what language it sounded like. */
    class Result {
        public final String text;
        public final String languageTag;   // e.g. "ar-EG", "ar-SA", "en-US"
        public final float confidence;
        public final boolean finalResult;

        public Result(String text, String languageTag, float confidence, boolean finalResult) {
            this.text = text;
            this.languageTag = languageTag;
            this.confidence = confidence;
            this.finalResult = finalResult;
        }
    }

    interface Listener {
        void onPartial(Result result);
        void onFinal(Result result);
        /** Human-readable, already in Arabic, safe to show. */
        void onError(String message);
        /** Called when the engine needs to be restarted; the service does that. */
        void onClosed();

        /** He started talking. Stop the voice now - this is barge-in. */
        default void onSpeechStarted() { }
    }

    /** Start a continuous session. The engine feeds [Listener] until stop(). */
    void start(Context context, Listener listener);

    void stop();

    /** Feed captured PCM when the engine does not own the microphone itself. */
    void pushAudio(short[] pcm16, int length, int sampleRate);

    boolean isAvailable(Context context);

    String describe();   // shown in settings: which engine, which language, what it costs
}
