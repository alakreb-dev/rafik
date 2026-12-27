package com.wanis.app.wake;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.util.ArrayList;
import java.util.List;

/**
 * Her name, learned from him, in the app, once.
 *
 * Five recordings of "يا نور" are reduced to their MFCC frames and kept in a
 * small file in private storage. Nothing leaves the phone, there is no account,
 * no key and no service: the only thing that can recognise his voice is the
 * phone that heard it.
 *
 * This works because the speaker is fixed. If نور ever ships to other people,
 * each of them enrolls their own five recordings - the same design, not a
 * weakened one.
 */
public final class WakeEnrollment {

    /** How many recordings make a profile. Five is enough to cover a voice's spread. */
    public static final int SAMPLES = 5;
    /** How long each recording is. "يا نور" takes about a second. */
    public static final int SAMPLE_MS = 1600;

    private static final String DIR = "wake";
    private static final String FILE = "templates.bin";
    private static final int MAGIC = 0x4E555231;      // "NUR1"

    /** What one recording turned out to be, for showing him he was heard. */
    public static final class Sample {
        public final boolean heard;
        public final int frames;
        public final int millis;
        public final double peak;

        Sample(boolean heard, int frames, int millis, double peak) {
            this.heard = heard;
            this.frames = frames;
            this.millis = millis;
            this.peak = peak;
        }

        public String describe() {
            if (!heard) return "مسمعتش حاجة واضحة";
            return String.format(java.util.Locale.US, "سمعت %.1f ثانية", millis / 1000.0);
        }
    }

    private final Context context;

    public WakeEnrollment(Context context) {
        this.context = context.getApplicationContext();
    }

    public boolean enrolled() {
        return !load().isEmpty();
    }

    public void clear() {
        File file = file();
        if (file.exists()) file.delete();
    }

    /** Records one sample from the microphone. The caller must own the mic. */
    public short[] record() {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        int samples = Mfcc.RATE * SAMPLE_MS / 1000;
        short[] buffer = new short[samples];
        int minimum = AudioRecord.getMinBufferSize(Mfcc.RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord recorder = null;
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, Mfcc.RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    Math.max(minimum, samples * 2));
            if (recorder.getState() != AudioRecord.STATE_INITIALIZED) return null;
            recorder.startRecording();
            int read = 0;
            while (read < samples) {
                int got = recorder.read(buffer, read, samples - read);
                if (got <= 0) break;
                read += got;
            }
            return read == samples ? buffer : null;
        } catch (Throwable t) {
            return null;
        } finally {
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

    /** Turns one recording into what the matcher stores, and says what it heard. */
    public Sample describe(short[] pcm) {
        if (pcm == null) return new Sample(false, 0, 0, 0);
        double peak = 0;
        for (short s : pcm) peak = Math.max(peak, Math.abs(s) / 32768.0);
        float[][] features = Mfcc.features(pcm, Mfcc.RATE);
        int millis = pcm.length * 1000 / Mfcc.RATE;
        return new Sample(features.length >= 5, features.length, millis, peak);
    }

    /** Saves the profile, or refuses when the recordings were not speech at all. */
    public boolean save(List<short[]> recordings) {
        List<float[][]> templates = new ArrayList<>();
        for (short[] recording : recordings) {
            float[][] features = Mfcc.features(recording, Mfcc.RATE);
            if (features.length >= 5) templates.add(features);
        }
        if (templates.size() < 2) return false;
        return saveTemplates(templates);
    }

    public boolean saveTemplates(List<float[][]> templates) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.exists() && !dir.mkdirs()) return false;
        try {
            DataOutputStream out = new DataOutputStream(new FileOutputStream(file()));
            try {
                out.writeInt(MAGIC);
                out.writeInt(templates.size());
                for (float[][] template : templates) {
                    out.writeInt(template.length);
                    for (float[] frame : template) {
                        for (float value : frame) out.writeFloat(value);
                    }
                }
            } finally {
                out.close();
            }
            return true;
        } catch (Throwable broken) {
            return false;
        }
    }

    public List<float[][]> load() {
        List<float[][]> templates = new ArrayList<>();
        File file = file();
        if (!file.exists()) return templates;
        try {
            DataInputStream in = new DataInputStream(new FileInputStream(file));
            try {
                if (in.readInt() != MAGIC) return templates;
                int count = in.readInt();
                if (count < 0 || count > 32) return templates;
                for (int t = 0; t < count; t++) {
                    int frames = in.readInt();
                    if (frames < 0 || frames > 4000) return templates;
                    float[][] template = new float[frames][Mfcc.COEFFS];
                    for (int f = 0; f < frames; f++) {
                        for (int c = 0; c < Mfcc.COEFFS; c++) template[f][c] = in.readFloat();
                    }
                    templates.add(template);
                }
            } finally {
                in.close();
            }
        } catch (Throwable broken) {
            return new ArrayList<>();
        }
        return templates;
    }

    private File file() {
        return new File(new File(context.getFilesDir(), DIR), FILE);
    }
}
