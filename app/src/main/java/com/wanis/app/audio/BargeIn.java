package com.wanis.app.audio;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;
import android.media.audiofx.AcousticEchoCanceler;
import android.os.Process;

/**
 * Barge-in while the app is talking, on a microphone the recogniser does not own.
 *
 * The on-device recogniser cannot do this: it gives us no echo reference, no raw
 * stream and no way to know whether a level came from the speaker or from him.
 * A raw AudioRecord with the platform echo canceller enabled can: the canceller
 * subtracts the speaker's own output before we measure anything, so what is left
 * to measure is mostly him.
 *
 * The bar is measured, not invented. During the first 600 ms of the reply the
 * canceller is doing its work and nobody should be interrupting yet, so that
 * window measures the speaker's own residual level through this phone's
 * canceller - the echo peak. After that he has to be louder than that peak by
 * both a ratio and an absolute margin, for 120 ms, before the voice stops.
 *
 * Honest limits, all device-dependent and none testable here:
 *  - if the platform's canceller does not reference the TTS output (media
 *    stream), the measured peak is the whole speaker, and the bar is
 *    correspondingly high - the tap remains the reliable way to interrupt;
 *  - if the phone mutes the microphone while it plays, nothing is measured and
 *    barge-in simply never fires;
 *  - an interruption inside the first 600 ms is deliberately missed, because
 *    that is the window used to measure.
 */
public class BargeIn {

    public interface Callback {
        /** He talked over the voice: stop speaking now. */
        void onBargeIn();

        /** This phone cannot do it; the closed-mic behaviour stays. */
        void onUnavailable(String reason);
    }

    private static final int RATE = 16000;
    private static final int FRAME_SAMPLES = RATE * 20 / 1000;   // 20 ms
    private static final int CALIBRATION_FRAMES = 30;            // 600 ms
    private static final int ONSET_FRAMES = 6;                   // 120 ms of him
    private static final double RATIO = 2.5;
    private static final double MARGIN = 220;

    private final Callback callback;

    private AudioRecord record;
    private AcousticEchoCanceler aec;
    private Thread thread;
    private volatile boolean running;

    public BargeIn(Callback callback) {
        this.callback = callback;
    }

    /** Whether the platform offers echo cancellation at all. Cheap, opens no device. */
    public static boolean possible() {
        return AcousticEchoCanceler.isAvailable();
    }

    public void start() {
        if (!possible()) {
            callback.onUnavailable("الجهاز مفيهوش إلغاء صدى");
            return;
        }
        int minBuffer = AudioRecord.getMinBufferSize(
                RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        if (minBuffer <= 0) {
            callback.onUnavailable("مفيش مايك للتداخل");
            return;
        }

        try {
            record = new AudioRecord(
                    MediaRecorder.AudioSource.VOICE_COMMUNICATION,
                    RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minBuffer, FRAME_SAMPLES * 2 * 4));
        } catch (RuntimeException e) {
            callback.onUnavailable("المايك مش راضي يفتح");
            return;
        }

        if (record.getState() != AudioRecord.STATE_INITIALIZED) {
            record.release();
            record = null;
            callback.onUnavailable("المايك مشغول");
            return;
        }

        try {
            aec = AcousticEchoCanceler.create(record.getAudioSessionId());
        } catch (RuntimeException e) {
            // Includes SecurityException when MODIFY_AUDIO_SETTINGS is not granted:
            // barge-in is off, the tap still works.
            releaseRecord();
            callback.onUnavailable("إلغاء الصدى مش مسموح");
            return;
        }
        if (aec == null) {
            releaseRecord();
            callback.onUnavailable("إلغاء الصدى مش راضي يشتغل");
            return;
        }
        int enabled = aec.setEnabled(true);
        if (enabled != AcousticEchoCanceler.SUCCESS) {
            android.util.Log.w("Nour", "AEC refused to enable: " + enabled);
        }

        running = true;
        record.startRecording();
        thread = new Thread(this::loop, "nour-barge");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    private void loop() {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO);
        short[] frame = new short[FRAME_SAMPLES];
        double echoPeak = 0;
        double bar = -1;
        int frames = 0;
        int onset = 0;

        while (running) {
            int read = record.read(frame, 0, frame.length);
            if (read <= 0) continue;
            double rms = rms(frame, read);
            frames++;

            if (frames <= CALIBRATION_FRAMES) {
                if (rms > echoPeak) echoPeak = rms;
                continue;
            }
            if (bar < 0) {
                bar = Math.max(echoPeak * RATIO, echoPeak + MARGIN);
                android.util.Log.i("Nour", "barge bar " + (int) bar
                        + " from measured echo peak " + (int) echoPeak);
            }

            if (rms > bar) {
                if (++onset >= ONSET_FRAMES) {
                    running = false;
                    callback.onBargeIn();
                    break;
                }
            } else {
                onset = 0;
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
            try { thread.join(300); } catch (InterruptedException ignored) { }
            thread = null;
        }
        if (aec != null) { aec.release(); aec = null; }
        releaseRecord();
    }

    private void releaseRecord() {
        if (record != null) {
            try { record.stop(); } catch (IllegalStateException ignored) { }
            record.release();
            record = null;
        }
    }
}
