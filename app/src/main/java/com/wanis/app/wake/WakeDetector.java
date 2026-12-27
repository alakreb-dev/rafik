package com.wanis.app.wake;

/**
 * The seam the wake word hangs on, so the choice of engine is a line of code
 * rather than a rewrite.
 *
 * Whatever implements this owns the microphone while it runs and nothing else
 * does. It listens for one phrase and nothing else: no transcription, no
 * recording, no upload. If it cannot run on this phone it says so and the
 * microphone stays closed.
 *
 * No working implementation ships yet. The third-party engine (Porcupine) is out:
 * it has no free tier, so it would stop working a week after install. The detector
 * is being written in this tree and trained on his own voice. A detector that is
 * not there must not leave a microphone open, so {@link #isAvailable} is part of
 * the contract, and the class that ships today says exactly that.
 */
public interface WakeDetector {

    interface Listener {
        /** The phrase was heard. The detector must release the microphone now. */
        void onWakeWord();

        /** This phone cannot run the detector; the mic stays closed. */
        void onUnavailable(String reason);
    }

    /** False when there is no engine or no model: nothing opens the microphone. */
    boolean isAvailable();

    /** Takes the microphone and listens for one phrase. */
    void start(Listener listener);

    /** Releases the microphone. Safe to call when not running. */
    void stop();

    boolean isRunning();

    /** For the settings screen and the battery report. */
    String describe();
}
