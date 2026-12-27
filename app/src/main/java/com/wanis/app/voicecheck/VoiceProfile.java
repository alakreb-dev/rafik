package com.wanis.app.voicecheck;

/**
 * A convenience, not an identity.
 *
 * This is not a voiceprint, not biometric identification, and it must never be
 * described as one. It is a coarse summary of how a voice sounds - roughly its
 * pitch and how its energy sits across the spectrum - used for one decision only:
 * whether the person who just said "يا نور" sounds like the person who enrolled.
 * It can be fooled by an imitation, by a cold, by a different room, and by a
 * recording. It buys one thing: someone else in the room saying her name usually
 * will not wake her.
 *
 * Pure Java on purpose: no Android here, so the maths is tested on a desktop JVM
 * before any phone sees it.
 */
public final class VoiceProfile {

    /** Log-spaced band centres, 150 Hz to 3.6 kHz. */
    public static final int BANDS = 12;
    public static final int VECTOR = BANDS + 2;   // + log pitch + pitch spread

    private static final int FRAME = 512;
    private static final int HOP = 256;
    private static final double MIN_RMS = 0.012;
    private static final double MIN_PITCH_HZ = 70;
    private static final double MAX_PITCH_HZ = 350;
    private static final double MIN_CORRELATION = 0.30;

    /** Weight of pitch against the spectrum: pitch is the strongest cue we have. */
    private static final double PITCH_WEIGHT = 2.0;
    private static final double SPREAD_WEIGHT = 0.5;
    private static final double BAND_WEIGHT = 1.0;
    /** A quarter of an octave in log-pitch, in the units the vector uses. */
    private static final double PITCH_SCALE = 0.25;
    private static final double SPREAD_SCALE = 0.15;
    private static final double BAND_SCALE = 1.0;

    /** Above this distance the voice is treated as someone else. */
    public static final double THRESHOLD = 1.15;

    private VoiceProfile() {
    }

    /** Null when there is not enough voice in the clip to say anything at all. */
    public static float[] features(short[] pcm, int rate) {
        if (pcm == null || pcm.length < FRAME * 2) return null;
        double[] bands = new double[BANDS];
        double[] pitches = new double[Math.max(1, pcm.length / HOP)];
        int voiced = 0;
        int pitchCount = 0;

        double[] window = new double[FRAME];
        for (int i = 0; i < FRAME; i++) {
            window[i] = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FRAME - 1));
        }

        for (int start = 0; start + FRAME <= pcm.length; start += HOP) {
            double energy = 0;
            double[] frame = new double[FRAME];
            for (int i = 0; i < FRAME; i++) {
                double s = pcm[start + i] / 32768.0;
                frame[i] = s * window[i];
                energy += s * s;
            }
            double rms = Math.sqrt(energy / FRAME);
            if (rms < MIN_RMS) continue;

            double pitch = pitch(frame, rate);
            if (pitch <= 0) continue;
            pitches[pitchCount++] = Math.log(pitch);

            double[] frameBands = bandEnergies(frame, rate);
            double total = 0;
            for (double b : frameBands) total += b;
            if (total <= 0) continue;
            for (int b = 0; b < BANDS; b++) {
                bands[b] += Math.log(1e-9 + frameBands[b] / total);
            }
            voiced++;
        }

        if (voiced < 3 || pitchCount < 3) return null;

        double[] sorted = new double[pitchCount];
        System.arraycopy(pitches, 0, sorted, 0, pitchCount);
        java.util.Arrays.sort(sorted);
        double median = sorted[pitchCount / 2];
        double variance = 0;
        for (int i = 0; i < pitchCount; i++) {
            double d = pitches[i] - median;
            variance += d * d;
        }
        double spread = Math.sqrt(variance / pitchCount);

        float[] vector = new float[VECTOR];
        vector[0] = (float) median;
        for (int b = 0; b < BANDS; b++) vector[1 + b] = (float) (bands[b] / voiced);
        vector[VECTOR - 1] = (float) spread;
        return vector;
    }

    /** The average of several enrollments: one sample is too easy to fool. */
    public static float[] average(java.util.List<float[]> samples) {
        if (samples == null || samples.isEmpty()) return null;
        float[] sum = new float[VECTOR];
        int count = 0;
        for (float[] sample : samples) {
            if (sample == null || sample.length != VECTOR) continue;
            for (int i = 0; i < VECTOR; i++) sum[i] += sample[i];
            count++;
        }
        if (count == 0) return null;
        for (int i = 0; i < VECTOR; i++) sum[i] /= count;
        return sum;
    }

    /** Distance in a fixed, documented scale: 0 is the same voice, above 1.15 is someone else. */
    public static double distance(float[] enrolled, float[] heard) {
        if (enrolled == null || heard == null
                || enrolled.length != VECTOR || heard.length != VECTOR) {
            return Double.MAX_VALUE;
        }
        double sum = 0;
        double d = (enrolled[0] - heard[0]) / PITCH_SCALE;
        sum += PITCH_WEIGHT * d * d;
        d = (enrolled[VECTOR - 1] - heard[VECTOR - 1]) / SPREAD_SCALE;
        sum += SPREAD_WEIGHT * d * d;
        for (int b = 1; b <= BANDS; b++) {
            double bd = (enrolled[b] - heard[b]) / BAND_SCALE;
            sum += BAND_WEIGHT * bd * bd;
        }
        return Math.sqrt(sum);
    }

    public static boolean matches(float[] enrolled, float[] heard) {
        return distance(enrolled, heard) <= THRESHOLD;
    }

    // -------------------------------------------------------------- internals

    /** Normalised autocorrelation peak in the human pitch range, or -1 when unvoiced. */
    private static double pitch(double[] frame, int rate) {
        int minLag = (int) (rate / MAX_PITCH_HZ);
        int maxLag = (int) (rate / MIN_PITCH_HZ);
        if (maxLag >= frame.length) maxLag = frame.length - 1;
        double best = 0;
        int bestLag = -1;
        for (int lag = minLag; lag <= maxLag; lag++) {
            double sum = 0;
            double energyA = 0;
            double energyB = 0;
            for (int i = 0; i + lag < frame.length; i++) {
                sum += frame[i] * frame[i + lag];
                energyA += frame[i] * frame[i];
                energyB += frame[i + lag] * frame[i + lag];
            }
            if (energyA <= 0 || energyB <= 0) continue;
            double correlation = sum / Math.sqrt(energyA * energyB);
            if (correlation > best) {
                best = correlation;
                bestLag = lag;
            }
        }
        if (bestLag < 0 || best < MIN_CORRELATION) return -1;
        return (double) rate / bestLag;
    }

    private static double[] bandEnergies(double[] frame, int rate) {
        double[] result = new double[BANDS];
        for (int b = 0; b < BANDS; b++) {
            double low = bandEdge(b);
            double high = bandEdge(b + 1);
            double centre = Math.sqrt(low * high);
            result[b] = goertzel(frame, rate, centre) + goertzel(frame, rate, centre * 1.12);
        }
        return result;
    }

    private static double bandEdge(int index) {
        return 150.0 * Math.pow(3600.0 / 150.0, index / (double) BANDS);
    }

    private static double goertzel(double[] frame, int rate, double frequency) {
        if (frequency >= rate / 2.0) return 0;
        double omega = 2 * Math.PI * frequency / rate;
        double coefficient = 2 * Math.cos(omega);
        double s1 = 0;
        double s2 = 0;
        for (double sample : frame) {
            double s0 = sample + coefficient * s1 - s2;
            s2 = s1;
            s1 = s0;
        }
        return s1 * s1 + s2 * s2 - coefficient * s1 * s2;
    }

    public static String encode(float[] vector) {
        if (vector == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < vector.length; i++) {
            if (i > 0) sb.append(',');
            sb.append(vector[i]);
        }
        return sb.toString();
    }

    public static float[] decode(String encoded) {
        if (encoded == null || encoded.isEmpty()) return null;
        String[] parts = encoded.split(",");
        if (parts.length != VECTOR) return null;
        float[] vector = new float[VECTOR];
        try {
            for (int i = 0; i < VECTOR; i++) vector[i] = Float.parseFloat(parts[i]);
        } catch (NumberFormatException broken) {
            return null;
        }
        return vector;
    }
}
