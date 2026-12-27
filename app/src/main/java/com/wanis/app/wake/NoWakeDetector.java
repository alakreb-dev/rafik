package com.wanis.app.wake;

/**
 * The seam with nothing behind it yet.
 *
 * Porcupine was the plan and it is out: Picovoice has no free tier, only a
 * seven-day trial and then an enterprise contract. A wake word that stops working
 * after a week is not a feature, so the detector is being written here instead,
 * trained on his own voice.
 *
 * Until that lands this class is what the seam returns, and it says so instead of
 * pretending: isAvailable() is false, so no microphone is ever opened, and the
 * switch explains itself in the same words the rest of the app uses for a missing
 * piece. Replacing this one line is the whole integration.
 */
final class NoWakeDetector implements WakeDetector {

    static final String REASON = "كلمة التنبيه لسه مش متثبتة في النسخة دي";

    NoWakeDetector() { }

    @Override
    public boolean isAvailable() {
        return false;
    }

    @Override
    public void start(Listener listener) {
        listener.onUnavailable(REASON);
    }

    @Override
    public void stop() {
        // Nothing was ever open.
    }

    @Override
    public boolean isRunning() {
        return false;
    }

    @Override
    public String describe() {
        return REASON;
    }
}
