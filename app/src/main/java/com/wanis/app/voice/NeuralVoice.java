package com.wanis.app.voice;

import android.content.Context;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;

/**
 * The voice he actually wants to hear: a neural Egyptian voice, free, over the
 * same read-aloud websocket his own project uses.
 *
 * What was measured rather than assumed, on 27 Dec 2026 against the live
 * service: `ar-EG-ShakirNeural` - the Egyptian male voice his repository names -
 * is refused now, the socket is closed before a single frame. `ar-EG-SalmaNeural`
 * works and is Egyptian but female. `ar-SY-LaithNeural`, `ar-JO-TaimNeural`,
 * `ar-SA-HamedNeural` and `ar-AE-HamdanNeural` all return real audio. So the
 * order below keeps Shakir first - if the service restores it, it wins with no
 * code change - then a male neighbour, then Salma.
 *
 * A voice that returns no audio is treated as dead and skipped for the rest of
 * the session; the winner is remembered, so this cost is paid once.
 */
public final class NeuralVoice {

    public interface Listener {
        void onStart();
        void onDone();
        void onError(String why);
        void onVoice(String voice, int bytes);
    }

    private static final String HOST = "speech.platform.bing.com";
    private static final String ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold";
    private static final String CHROME_VERSION = "143.0.3650.75";
    private static final String PATH =
            "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken="
                    + EdgeGec.TRUSTED_TOKEN;
    /**
     * Short on purpose. A network that is present but broken used to cost a
     * minute of silence, one 15-second attempt per voice; silence is what makes
     * it feel dead.
     */
    private static final int ATTEMPT_TIMEOUT_MS = 4500;
    private static final long TOTAL_BUDGET_MS = 9000;

    /** In order of preference; the first that returns audio is remembered. */
    private static final String[] VOICES = {
            "ar-EG-SalmaNeural",     // Egyptian, female: her voice, and the reliable one
            "ar-EG-ShakirNeural",    // Egyptian male, kept as a fallback only
            "ar-SA-HamedNeural",     // male, formal
            "ar-SY-LaithNeural",     // male, Levantine
    };

    private final Context context;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private MediaPlayer player;
    private Thread worker;
    private volatile boolean stopped;
    private volatile String chosen = null;
    private final boolean[] dead = new boolean[VOICES.length];

    public NeuralVoice(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    public String chosenVoice() {
        return chosen;
    }

    /** Fetches and plays. Always off the main thread; never throws to the caller. */
    public void speak(final String text) {
        stop();
        stopped = false;
        worker = new Thread(() -> {
            String voice = null;
            byte[] audio = null;
            long deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS;
            for (int i = 0; i < VOICES.length; i++) {
                if (dead[i]) continue;
                if (chosen != null && !VOICES[i].equals(chosen)) continue;
                if (System.currentTimeMillis() > deadline) break;
                try {
                    byte[] got = EdgeSpeech.synth(text, VOICES[i], ATTEMPT_TIMEOUT_MS);
                    if (got != null && got.length > 500) {
                        voice = VOICES[i];
                        audio = got;
                        break;
                    }
                    dead[i] = true;
                    android.util.Log.w("Nour", "voice returned no audio: " + VOICES[i]);
                } catch (EdgeSpeech.NoNetwork e) {
                    // The network is present but not working. Trying the other three
                    // voices would only add silence, so the phone speaks instead.
                    android.util.Log.w("Nour", "no network for the voice: " + e.getMessage());
                    chosen = null;
                    break;
                } catch (IOException e) {
                    dead[i] = true;
                    if (VOICES[i].equals(chosen)) chosen = null;
                    android.util.Log.w("Nour", "voice failed: " + VOICES[i] + " " + e.getMessage());
                }
                if (chosen != null) break;
            }
            if (audio == null) {
                ui.post(() -> listener.onError("الصوت الأونلاين مش عارف يشتغل"));
                return;
            }
            chosen = voice;
            final byte[] data = audio;
            final String usedVoice = voice;
            if (stopped) return;
            ui.post(() -> play(data, usedVoice));
        }, "nour-voice");
        worker.start();
    }

    private void play(byte[] mp3, String voice) {
        if (stopped) return;
        try {
            File file = new File(context.getCacheDir(), "say-" + System.nanoTime() + ".mp3");
            FileOutputStream out = new FileOutputStream(file);
            out.write(mp3);
            out.close();
            player = new MediaPlayer();
            player.setDataSource(context, Uri.fromFile(file));
            player.setOnCompletionListener(mp -> {
                releasePlayer();
                file.delete();
                listener.onDone();
            });
            player.setOnErrorListener((mp, what, extra) -> {
                releasePlayer();
                file.delete();
                listener.onError("الملف الصوتي مش بيتقرا");
                return true;
            });
            player.prepare();
            listener.onStart();
            listener.onVoice(voice, mp3.length);
            player.start();
        } catch (IOException | RuntimeException e) {
            releasePlayer();
            listener.onError("الصوت الأونلاين مش عارف يشتغل");
        }
    }

    private void releasePlayer() {
        if (player != null) {
            try { player.release(); } catch (RuntimeException ignored) { }
            player = null;
        }
    }

    public void stop() {
        stopped = true;
        ui.post(() -> {
            if (player != null) {
                try { player.stop(); } catch (RuntimeException ignored) { }
                releasePlayer();
            }
        });
    }

    public void shutdown() {
        stop();
        if (worker != null) {
            worker.interrupt();
            worker = null;
        }
    }
}
