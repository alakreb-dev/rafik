package com.wanis.app.wake;

/**
 * The front end of the keyword spotter: the shape of a short sound, as numbers.
 *
 * Thirteen cepstral coefficients per 10 ms, from 25 ms windows of 16 kHz audio,
 * with the per-utterance mean removed so the same phrase at a different distance
 * from the phone looks the same. This is deliberately the classic recipe: it is
 * old, it is cheap, and for a fixed phrase from a fixed speaker it is enough.
 *
 * Pure Java, no Android: the maths is checked on a desktop JVM first.
 */
public final class Mfcc {

    public static final int RATE = 16000;
    static final int FRAME = 400;      // 25 ms
    static final int HOP = 160;        // 10 ms
    static final int FFT = 512;
    static final int FILTERS = 26;
    public static final int COEFFS = 13;

    private static final double LOW_HZ = 80;
    private static final double HIGH_HZ = 7600;

    private Mfcc() {
    }

    /** One row per frame. Empty when there is nothing above the noise floor. */
    public static float[][] features(short[] pcm, int rate) {
        if (pcm == null || pcm.length < FRAME) return new float[0][];
        int frames = 1 + (pcm.length - FRAME) / HOP;
        double[][] power = new double[frames][];
        int kept = 0;

        double[] window = new double[FRAME];
        for (int i = 0; i < FRAME; i++) {
            window[i] = 0.54 - 0.46 * Math.cos(2 * Math.PI * i / (FRAME - 1));
        }
        int[][] filters = filterbank(rate);

        for (int f = 0; f < frames; f++) {
            double energy = 0;
            double[] re = new double[FFT];
            double[] im = new double[FFT];
            int start = f * HOP;
            for (int i = 0; i < FRAME; i++) {
                double s = pcm[start + i] / 32768.0;
                energy += s * s;
                re[i] = s * window[i];
            }
            if (Math.sqrt(energy / FRAME) < 0.004) continue;   // silence, not a frame
            fft(re, im);
            double[] bands = new double[FILTERS];
            for (int b = 0; b < FILTERS; b++) {
                double sum = 0;
                for (int k = filters[b][0]; k <= filters[b][1]; k++) {
                    double magnitude = Math.sqrt(re[k] * re[k] + im[k] * im[k]);
                    double weight = triangle(k, filters[b]);
                    sum += weight * magnitude * magnitude;
                }
                bands[b] = Math.log(1e-10 + sum);
            }
            power[kept++] = bands;
        }
        if (kept < 3) return new float[0][];

        float[][] out = new float[kept][COEFFS];
        double[] mean = new double[COEFFS];
        for (int f = 0; f < kept; f++) {
            for (int c = 0; c < COEFFS; c++) {
                double value = 0;
                for (int b = 0; b < FILTERS; b++) {
                    value += power[f][b] * Math.cos(Math.PI * c * (b + 0.5) / FILTERS);
                }
                out[f][c] = (float) value;
                mean[c] += value;
            }
        }
        for (int c = 0; c < COEFFS; c++) mean[c] /= kept;
        for (int f = 0; f < kept; f++) {
            for (int c = 0; c < COEFFS; c++) out[f][c] -= (float) mean[c];
        }
        return out;
    }

    /**
     * Dynamic time warping: how far apart two sounds are when each is allowed to
     * be spoken at its own speed. Normalised by the length of the path, so a long
     * and a short recording are comparable.
     */
    public static double distance(float[][] a, float[][] b) {
        if (a == null || b == null || a.length == 0 || b.length == 0) return Double.MAX_VALUE;
        int n = a.length;
        int m = b.length;
        int band = Math.max(12, Math.max(n, m) / 3);       // speaking rate, not free-for-all
        double[][] cost = new double[n + 1][m + 1];
        int[][] steps = new int[n + 1][m + 1];
        for (int i = 0; i <= n; i++) {
            for (int j = 0; j <= m; j++) cost[i][j] = Double.MAX_VALUE;
        }
        cost[0][0] = 0;
        for (int i = 1; i <= n; i++) {
            int from = Math.max(1, i - band);
            int to = Math.min(m, i + band);
            for (int j = from; j <= to; j++) {
                double local = frameDistance(a[i - 1], b[j - 1]);
                double best = cost[i - 1][j - 1];
                int step = 1;
                if (cost[i - 1][j] < best) { best = cost[i - 1][j]; step = 2; }
                if (cost[i][j - 1] < best) { best = cost[i][j - 1]; step = 3; }
                if (best == Double.MAX_VALUE) continue;
                cost[i][j] = local + best;
                steps[i][j] = step;
            }
        }
        if (cost[n][m] == Double.MAX_VALUE) return Double.MAX_VALUE;
        // Count the path so the score does not reward a short, cheap alignment.
        int length = 0;
        int i = n;
        int j = m;
        while (i > 0 && j > 0) {
            int step = steps[i][j];
            length++;
            if (step == 2) i--;
            else if (step == 3) j--;
            else { i--; j--; }
        }
        double raw = cost[n][m] / Math.max(1, length);
        // Scale-free: divide by how big the two sounds are, so the score means
        // "how different" rather than "how loud the coefficients happen to be".
        double scale = 0.5 * (meanNorm(a) + meanNorm(b));
        return scale <= 0 ? Double.MAX_VALUE : raw / scale;
    }

    /** Root-mean-square of a slice, 0..1. */
    public static double rms(short[] pcm, int from, int to) {
        if (pcm == null) return 0;
        int start = Math.max(0, from);
        int end = Math.min(pcm.length, to);
        if (end <= start) return 0;
        double sum = 0;
        for (int i = start; i < end; i++) {
            double s = pcm[i] / 32768.0;
            sum += s * s;
        }
        return Math.sqrt(sum / (end - start));
    }

    // ---------------------------------------------------------------- internals

    private static double meanNorm(float[][] frames) {
        double sum = 0;
        for (float[] frame : frames) {
            double norm = 0;
            for (float value : frame) norm += value * value;
            sum += Math.sqrt(norm);
        }
        return sum / Math.max(1, frames.length);
    }

    private static double frameDistance(float[] a, float[] b) {
        double sum = 0;
        for (int c = 0; c < COEFFS; c++) {
            double d = a[c] - b[c];
            sum += d * d;
        }
        return Math.sqrt(sum);
    }

    private static double triangle(int k, int[] filter) {
        if (k <= filter[0] || k >= filter[2]) return 0;
        if (k <= filter[1]) return (double) (k - filter[0]) / Math.max(1, filter[1] - filter[0]);
        return (double) (filter[2] - k) / Math.max(1, filter[2] - filter[1]);
    }

    /** {start, centre, end} bin indexes per mel filter. */
    private static int[][] filterbank(int rate) {
        int[][] filters = new int[FILTERS][3];
        double lowMel = hzToMel(LOW_HZ);
        double highMel = hzToMel(Math.min(HIGH_HZ, rate / 2.0 - 100));
        for (int b = 0; b < FILTERS; b++) {
            double mel = lowMel + (highMel - lowMel) * b / (FILTERS + 1.0);
            double left = melToHz(lowMel + (highMel - lowMel) * (b - 1) / (FILTERS + 1.0));
            double right = melToHz(lowMel + (highMel - lowMel) * (b + 1) / (FILTERS + 1.0));
            filters[b][0] = Math.max(0, bin(left, rate));
            filters[b][1] = Math.max(1, bin(melToHz(mel), rate));
            filters[b][2] = Math.min(FFT / 2 - 1, Math.max(2, bin(right, rate)));
        }
        return filters;
    }

    private static int bin(double hz, int rate) {
        return (int) Math.round(hz * FFT / rate);
    }

    private static double hzToMel(double hz) {
        return 2595.0 * Math.log10(1 + hz / 700.0);
    }

    private static double melToHz(double mel) {
        return 700.0 * (Math.pow(10, mel / 2595.0) - 1);
    }

    private static void fft(double[] re, double[] im) {
        int n = re.length;
        for (int i = 1, j = 0; i < n; i++) {
            int bit = n >> 1;
            for (; (j & bit) != 0; bit >>= 1) j ^= bit;
            j ^= bit;
            if (i < j) {
                double t = re[i]; re[i] = re[j]; re[j] = t;
                t = im[i]; im[i] = im[j]; im[j] = t;
            }
        }
        for (int len = 2; len <= n; len <<= 1) {
            double angle = -2 * Math.PI / len;
            double wr = Math.cos(angle);
            double wi = Math.sin(angle);
            for (int i = 0; i < n; i += len) {
                double cr = 1;
                double ci = 0;
                for (int k = 0; k < len / 2; k++) {
                    int a = i + k;
                    int b = a + len / 2;
                    double xr = re[b] * cr - im[b] * ci;
                    double xi = re[b] * ci + im[b] * cr;
                    re[b] = re[a] - xr;
                    im[b] = im[a] - xi;
                    re[a] += xr;
                    im[a] += xi;
                    double nr = cr * wr - ci * wi;
                    ci = cr * wi + ci * wr;
                    cr = nr;
                }
            }
        }
    }
}
