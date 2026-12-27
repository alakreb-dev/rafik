package com.wanis.app.voicecheck;

import android.Manifest;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.util.ArrayList;
import java.util.List;

/**
 * A convenience, not an identity. Read {@link VoiceProfile} before changing this.
 *
 * It answers one question - does the person who just said her name sound like the
 * person who enrolled - and it is used for nothing else. It never claims to know
 * who someone is, it cannot stop an imitation or a recording, and it fails open:
 * when it cannot tell, she asks "مين معايا؟" instead of ignoring him, and a wrong
 * answer only means she does not use what she remembers about him for that
 * conversation. It never locks her.
 */
public final class VoiceCheck {

    public enum Gate {
        /** No enrollment, so the gate is off and everyone is him. */
        NO_PROFILE,
        /** Sounds like the enrolled voice. */
        MATCH,
        /** Sounds like someone else, or not enough voice to tell. */
        ASK_WHO
    }

    private static final int RATE = 16000;
    private static final String FILE = "nour-voice";
    private static final String KEY_PROFILE = "profile";

    private final Context context;
    private final SharedPreferences prefs;

    public VoiceCheck(Context context) {
        this.context = context.getApplicationContext();
        this.prefs = this.context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public boolean hasProfile() {
        return VoiceProfile.decode(prefs.getString(KEY_PROFILE, "")) != null;
    }

    public void clear() {
        prefs.edit().remove(KEY_PROFILE).apply();
    }

    public void save(float[] profile) {
        prefs.edit().putString(KEY_PROFILE, VoiceProfile.encode(profile)).apply();
    }

    /** Three enrollments averaged; one sample is too easy to fool. */
    public boolean enroll(List<short[]> samples) {
        List<float[]> features = new ArrayList<>();
        for (short[] sample : samples) {
            float[] f = VoiceProfile.features(sample, RATE);
            if (f != null) features.add(f);
        }
        float[] profile = VoiceProfile.average(features);
        if (profile == null) return false;
        save(profile);
        return true;
    }

    public Gate gate(short[] pcm) {
        float[] enrolled = VoiceProfile.decode(prefs.getString(KEY_PROFILE, ""));
        if (enrolled == null) return Gate.NO_PROFILE;
        float[] heard = VoiceProfile.features(pcm, RATE);
        if (heard == null) return Gate.ASK_WHO;      // nothing to compare: ask, never ignore
        return VoiceProfile.matches(enrolled, heard) ? Gate.MATCH : Gate.ASK_WHO;
    }

    /**
     * Records a short clip from the microphone. The caller must own the
     * microphone - the detector and the recogniser are stopped before this runs.
     */
    public short[] record(int milliseconds) {
        if (context.checkSelfPermission(Manifest.permission.RECORD_AUDIO)
                != PackageManager.PERMISSION_GRANTED) {
            return null;
        }
        int samples = RATE * milliseconds / 1000;
        short[] buffer = new short[samples];
        int minimum = AudioRecord.getMinBufferSize(RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioRecord recorder = null;
        try {
            recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, RATE,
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
}
