package com.nexus.companion.audio;

import android.content.Context;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Build;
import android.os.Process;

/**
 * The microphone, continuously.
 *
 * Why not SpeechRecognizer: it recognises one utterance and stops, and the
 * restart gap is exactly where the first word of the next sentence lands. This
 * class keeps a single AudioRecord open and does its own voice-activity
 * detection, which is also what makes barge-in possible - it can see that he has
 * started talking while the app is still speaking.
 *
 * NEVER RUN ON A PHONE. Written against the Android audio APIs; the echo
 * cancellation behaviour in particular is device-dependent and has to be
 * verified on his Redmi before anything is claimed about it.
 */
public class Listener {

    public interface Callback {
        /** He started talking. Stop the voice now - this is barge-in. */
        void onSpeechStart();

        /** An utterance ended; the buffer holds it, ready for the engine. */
        void onUtterance(short[] pcm, int length);

        /** Nothing has been said for a while. */
        void onSilence();

        /** The device reports no echo cancellation; barge-in may be unreliable. */
        void onNoEchoCancellation();
    }

    private static final int RATE = 16000;
    private static final int FRAME_MS = 20;
    private static final int FRAME_SAMPLES = RATE * FRAME_MS / 1000;

    private final Context context;
    private final Callback callback;

    private AudioRecord record;
    private AcousticEchoCanceler aec;
    private Thread thread;
    private volatile boolean running;

    /** Energy above this (RMS of a 20 ms frame) counts as speech. Tuned by ear. */
    private double speechThreshold = 900;
    /** Frames of speech needed before we believe it (avoids clicks). */
    private static final int ONSET_FRAMES = 3;
    /** Frames of silence that end an utterance. */
    private static final int HANGOVER_FRAMES = 30;   // 600 ms

    public Listener(Context context, Callback callback) {
        this.context = context;
        this.callback = callback;
    }

    public boolean hasEchoCancellation() {
        return AcousticEchoCanceler.isAvailable();
    }

    public void start() {
        if (running) return;
        int minBuffer = AudioRecord.getMinBufferSize(
                RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            callback.onSilence();
            return;
        }

        // VOICE_COMMUNICATION is the source that gets hardware echo cancellation
        // on most phones. Without it the app hears its own voice and barge-in
        // fires on every sentence.
        record = new AudioRecord(
                MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minBuffer, FRAME_SAMPLES * 2 * 4));

        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            record = null;
            callback.onSilence();
            return;
        }

        if (AcousticEchoCanceler.isAvailable()) {
            aec = AcousticEchoCanceler.create(record.getAudioSessionId());
            if (aec != null) aec.setEnabled(true);
        } else {
            callback.onNoEchoCancellation();
        }

        running = true;
        record.startRecording();
        thread = new Thread(this::loop, "rafik-listener");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    private void loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        short[] frame = new short[FRAME_SAMPLES];
        short[] utterance = new short[RATE * 30];      // up to 30 s
        int filled = 0;
        int onset = 0;
        int hangover = 0;
        boolean speaking = false;

        while (running) {
            int read = record.read(frame, 0, frame.length);
            if (read <= 0) continue;

            double rms = rms(frame, read);
            boolean voiced = rms > speechThreshold;

            if (!speaking) {
                if (voiced) {
                    if (++onset >= ONSET_FRAMES) {
                        speaking = true;
                        hangover = 0;
                        filled = 0;
                        callback.onSpeechStart();     // barge-in happens here
                    }
                } else {
                    onset = 0;
                    callback.onSilence();
                }
            }

            if (speaking) {
                int copy = Math.min(read, utterance.length - filled);
                System.arraycopy(frame, 0, utterance, filled, copy);
                filled += copy;
                if (voiced) hangover = 0; else hangover++;

                if (hangover >= HANGOVER_FRAMES || filled >= utterance.length) {
                    speaking = false;
                    short[] out = new short[filled];
                    System.arraycopy(utterance, 0, out, 0, filled);
                    callback.onUtterance(out, filled);
                    filled = 0;
                    onset = 0;
                }
            }
        }
    }

    private static double rms(short[] buf, int length) {
        double sum = 0;
        for (int i = 0; i < length; i++) sum += (double) buf[i] * buf[i];
        return Math.sqrt(sum / Math.max(1, length));
    }

    public void stop() {
        running = false;
        if (thread != null) {
            try { thread.join(500); } catch (InterruptedException ignored) { }
            thread = null;
        }
        if (aec != null) { aec.release(); aec = null; }
        if (record != null) {
            try { record.stop(); } catch (IllegalStateException ignored) { }
            record.release();
            record = null;
        }
    }

    public void setSpeechThreshold(double value) {
        this.speechThreshold = value;
    }
}
