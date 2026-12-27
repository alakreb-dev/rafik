package com.wanis.app.wake;

import java.util.ArrayList;
import java.util.List;

/**
 * Her name, as a handful of his own recordings.
 *
 * Template matching: the phrase is short and the speaker is fixed, which is the
 * case this method was built for and the case it is good at. Every enrolled
 * recording is compared to what she just heard with dynamic time warping, so
 * speaking a little faster or slower does not matter, and the best one wins.
 *
 * The threshold is the whole product decision: too tight and she ignores him,
 * which is the failure that cannot be tolerated; too loose and the television
 * wakes her, which is annoying but recoverable. So it is biased toward catching
 * him, and the sensitivity setting moves it.
 */
public final class KeywordMatcher {

    /** Sensitivities, low to high: how far from the enrollments she still listens. */
    private static final double[] THRESHOLDS = {0.62, 0.74, 0.88};
    public static final int DEFAULT_SENSITIVITY = 1;

    private final List<float[][]> templates = new ArrayList<>();
    private final int sensitivity;

    public KeywordMatcher(List<float[][]> enrollments) {
        this(enrollments, DEFAULT_SENSITIVITY);
    }

    public KeywordMatcher(List<float[][]> enrollments, int sensitivity) {
        if (enrollments != null) {
            for (float[][] template : enrollments) {
                if (template != null && template.length >= 5) templates.add(template);
            }
        }
        this.sensitivity = Math.max(0, Math.min(THRESHOLDS.length - 1, sensitivity));
    }

    public boolean ready() {
        return !templates.isEmpty();
    }

    public int size() {
        return templates.size();
    }

    public double threshold() {
        return THRESHOLDS[sensitivity];
    }

    /** The distance to the closest enrollment, or MAX_VALUE when there is nothing to compare. */
    public double best(float[][] utterance) {
        if (utterance == null || utterance.length < 5 || templates.isEmpty()) {
            return Double.MAX_VALUE;
        }
        double best = Double.MAX_VALUE;
        for (float[][] template : templates) {
            best = Math.min(best, Mfcc.distance(utterance, template));
        }
        return best;
    }

    public boolean matches(float[][] utterance) {
        return best(utterance) <= threshold();
    }

    public static double thresholdFor(int sensitivity) {
        return THRESHOLDS[Math.max(0, Math.min(THRESHOLDS.length - 1, sensitivity))];
    }

    public static String describe(int sensitivity) {
        switch (Math.max(0, Math.min(2, sensitivity))) {
            case 0: return "حساسية قليلة";
            case 2: return "حساسية عالية";
            default: return "حساسية عادية";
        }
    }
}
