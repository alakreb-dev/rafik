package com.wanis.app.wake;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.util.Log;

import java.util.List;

/**
 * The always-on listener: her name, learned from him, matched on the phone.
 *
 * It listens for one phrase and does nothing else with the audio. Frames are
 * held in a two-second ring buffer, a cheap energy gate decides when someone is
 * speaking, and only when a stretch of speech ends does the expensive part run:
 * MFCC features and a warped comparison against his five recordings. Nothing is
 * recorded to disk, nothing is transcribed, and nothing is uploaded.
 *
 * The bias is deliberate. Missing him is the failure that makes her useless, so
 * the gate opens easily and the threshold sits where a stranger's phrase usually
 * does not match. A false wake costs a "نعم؟" and fifteen quiet seconds.
 */
public final class KeywordSpotter implements WakeDetector {

    private static final String TAG = "NourWake";
    /** Two seconds: longer than "يا نور" at any speaking rate, short enough to stay cheap. */
    private static final int BUFFER_SAMPLES = Mfcc.RATE * 2;
    private static final int CHUNK = Mfcc.RATE / 10;            // 100 ms per read
    private static final int MIN_SPEECH_MS = 250;
    private static final int MAX_SPEECH_MS = 1500;
    private static final int SILENCE_ENDS_MS = 220;
    private static final long DEBOUNCE_MS = 2500;

    private final Context context;
    private final WakePrefs prefs;
    private final WakeEnrollment enrollment;
    private final WakeMeter meter;

    private volatile boolean running;
    private Thread thread;
    private String unavailable = "";

    public KeywordSpotter(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = new WakePrefs(this.context);
        this.enrollment = new WakeEnrollment(this.context);
        this.meter = new WakeMeter(this.context);
    }

    @Override
    public boolean isAvailable() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            unavailable = "محتاجة إذن المايك";
            return false;
        }
        if (!enrollment.enrolled()) {
            unavailable = "لسه مسمعتش اسمي منك. قول «يا نور» خمس مرات مرة واحدة.";
            return false;
        }
        unavailable = "";
        return true;
    }

    @Override
    public void start(final Listener listener) {
        if (running) return;
        if (!isAvailable()) {
            listener.onUnavailable(unavailable);
            return;
        }
        final KeywordMatcher matcher =
                new KeywordMatcher(enrollment.load(), prefs.sensitivity());
        if (!matcher.ready()) {
            listener.onUnavailable("التسجيلات مش كفاية");
            return;
        }
        running = true;
        thread = new Thread(() -> listen(matcher, listener), "nour-keyword");
        thread.setDaemon(true);
        thread.start();
        Log.i(TAG, "listening for her name: " + matcher.size() + " templates, "
                + KeywordMatcher.describe(prefs.sensitivity()));
    }

    @Override
    public void stop() {
        running = false;
        Thread current = thread;
        thread = null;
        if (current != null) {
            try {
                current.join(600);      // the record loop notices on its next read
            } catch (InterruptedException interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }

    @Override
    public boolean isRunning() {
        return running;
    }

    @Override
    public String describe() {
        if (!enrollment.enrolled()) return "كلمة التنبيه: محتاجة تسجيل";
        return "كلمة التنبيه: " + enrollment.load().size() + " تسجيل، "
                + KeywordMatcher.describe(prefs.sensitivity());
    }

    public String batteryReport() {
        return meter.report();
    }

    // ---------------------------------------------------------------- listening

    private void listen(KeywordMatcher matcher, Listener listener) {
        AudioRecord recorder = null;
        short[] ring = new short[BUFFER_SAMPLES];
        int writeAt = 0;
        double noiseFloor = 0.004;
        long lastWakeAt = 0;
        int speechMs = 0;
        int silenceMs = 0;
        boolean inSpeech = false;
        int speechStart = -1;
        int speechEnd = -1;
        int sinceSpeechStart = 0;

        try {
            int minimum = AudioRecord.getMinBufferSize(Mfcc.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Mfcc.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minimum, CHUNK * 4));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
                listener.onUnavailable("المايك مش راضي يفتح");
                return;
            }
            recorder.startRecording();
            meter.start();
            short[] chunk = new short[CHUNK];
            int totalSamples = 0;

            while (running) {
                int read = recorder.read(chunk, 0, chunk.length);
                if (read <= 0) {
                    if (!running) break;
                    continue;
                }
                for (int i = 0; i < read; i++) {
                    ring[writeAt] = chunk[i];
                    writeAt = (writeAt + 1) % ring.length;
                }
                totalSamples += read;

                double rms = Mfcc.rms(chunk, 0, read);
                if (rms < noiseFloor * 2.2) {
                    // Nothing happening: let the floor follow the room, slowly.
                    noiseFloor = noiseFloor * 0.98 + rms * 0.02;
                }
                boolean loud = rms > Math.max(0.010, noiseFloor * 2.2);
                int chunkMs = read * 1000 / Mfcc.RATE;

                if (loud) {
                    if (!inSpeech) {
                        inSpeech = true;
                        speechStart = writeAt - read;      // where this chunk began
                        speechMs = 0;
                        silenceMs = 0;
                        sinceSpeechStart = 0;
                    }
                    speechMs += chunkMs;
                    sinceSpeechStart += chunkMs;
                    silenceMs = 0;
                    speechEnd = writeAt;
                } else if (inSpeech) {
                    silenceMs += chunkMs;
                    if (silenceMs >= SILENCE_ENDS_MS || sinceSpeechStart >= MAX_SPEECH_MS) {
                        inSpeech = false;
                        if (speechMs >= MIN_SPEECH_MS
                                && System.currentTimeMillis() - lastWakeAt > DEBOUNCE_MS) {
                            short[] utterance = window(ring, speechStart, speechEnd);
                            if (utterance != null) {
                                float[][] features = Mfcc.features(utterance, Mfcc.RATE);
                                double distance = matcher.best(features);
                                if (distance <= matcher.threshold()) {
                                    lastWakeAt = System.currentTimeMillis();
                                    Log.i(TAG, String.format(java.util.Locale.US,
                                            "heard her name, distance %.3f (threshold %.2f)",
                                            distance, matcher.threshold()));
                                    running = false;
                                    listener.onWakeWord();
                                    break;
                                }
                            }
                        }
                    }
                }
                if (totalSamples % (Mfcc.RATE * 30) < read) {
                    Log.i(TAG, "still listening, floor " + String.format(java.util.Locale.US, "%.4f", noiseFloor));
                }
            }
        } catch (Throwable broken) {
            Log.w(TAG, "the keyword thread stopped", broken);
            if (running) listener.onUnavailable("الاستماع وقف: " + broken.getClass().getSimpleName());
        } finally {
            running = false;
            Log.i(TAG, "battery while listening: " + meter.report());
            if (recorder != null) {
                try {
                    recorder.stop();
                } catch (Throwable ignored) {
                    // already stopped
                }
                recorder.release();
            }
        }
    }

    /** The audio from the start of the speech to its end, in order, or null. */
    private static short[] window(short[] ring, int start, int end) {
        if (start < 0 || end < 0) return null;
        int length = end - start;
        if (length <= 0) length += ring.length;          // wrapped
        if (length <= 0 || length > ring.length) return null;
        short[] out = new short[length];
        int from = ((start % ring.length) + ring.length) % ring.length;
        for (int i = 0; i < length; i++) {
            out[i] = ring[(from + i) % ring.length];
        }
        return out;
    }
}
