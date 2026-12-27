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
 * Measured on 27 Dec 2026 against the live service: `ar-EG-SalmaNeural` answers in
 * 0.6-0.8 s and is the voice that matches نور; `ar-EG-ShakirNeural` is throttled
 * (3-18 s, and it resets the connection); the Levantine and Gulf male voices are
 * reliable. Salma is first, the rest are fallbacks.
 *
 * Tone lives in the SSML: rate and pitch are set per reply from the expression
 * the brain chose, so a joke and an apology do not come out in the same voice.
 * A reply may arrive in several pieces, fetched separately and played back to
 * back - that is how the pause after the opening line becomes a real pause.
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

    /** His own defaults from lib/tts.js: slower and a touch lower than the service's. */
    private static final String RATE = "-8%";
    private static final String PITCH = "-2Hz";

    private static final String[] VOICES = {
            "ar-EG-SalmaNeural",     // Egyptian, female: her voice, and the reliable one
            "ar-EG-ShakirNeural",    // Egyptian male, kept as a fallback only
            "ar-SA-HamedNeural",     // male, formal
            "ar-SY-LaithNeural",     // male, Levantine
    };

    private final Context context;
    private final Listener listener;
    private final VoiceCache cache;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private MediaPlayer player;
    private Thread worker;
    private volatile boolean stopped;
    private volatile String chosen = null;
    private volatile String sessionVoice = null;
    private final boolean[] dead = new boolean[VOICES.length];

    public NeuralVoice(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.cache = new VoiceCache(this.context);
    }

    public String chosenVoice() {
        return chosen;
    }

    public void speak(String text) {
        speak(new String[]{text}, "normal");
    }

    /**
     * Fetches and plays, in order, with the tone the expression asked for.
     *
     * The pieces are fetched in parallel: a two-part opening line fetched one
     * after the other cost nearly four seconds of silence before she said
     * anything, and silence is the thing that makes it feel dead.
     */
    public void speak(final String[] parts, final String style) {
        stop();
        stopped = false;
        final String[] ratePitch = prosody(style);
        worker = new Thread(() -> {
            final byte[][] clips = new byte[parts.length][];
            final String[] voiceUsed = new String[1];
            final long deadline = System.currentTimeMillis() + TOTAL_BUDGET_MS;
            final boolean[] networkDown = new boolean[1];

            Thread[] fetchers = new Thread[parts.length];
            for (int i = 0; i < parts.length; i++) {
                final int idx = i;
                fetchers[i] = new Thread(() -> {
                    if (parts[idx] == null || parts[idx].trim().isEmpty()) return;
                    byte[] audio = fetchOne(parts[idx], ratePitch, deadline, voiceUsed, networkDown);
                    clips[idx] = audio;
                }, "nour-voice-" + i);
                fetchers[i].start();
            }
            // Wait only for the first piece: the rest are fetched while it plays,
            // so the silence before the first word is one fetch, not all of them.
            try { fetchers[0].join(ATTEMPT_TIMEOUT_MS + 1500L); } catch (InterruptedException ignored) { }
            if (stopped) return;
            if (networkDown[0]) {
                chosen = null;
                ui.post(() -> listener.onError("مفيش نت للصوت"));
                return;
            }
            if (clips[0] == null) {
                ui.post(() -> listener.onError("الصوت الأونلاين مش عارف يشتغل"));
                return;
            }
            ui.post(() -> playSequence(clips));
        }, "nour-voice");
        worker.start();
    }

    /** One piece: the first voice that answers, remembered for the next one. */
    private byte[] fetchOne(String text, String[] ratePitch, long deadline,
                            String[] voiceUsed, boolean[] networkDown) {
        for (int i = 0; i < VOICES.length; i++) {
            synchronized (this) {
                if (dead[i]) continue;
                if (chosen != null && !VOICES[i].equals(chosen)) continue;
                if (voiceUsed[0] != null && !VOICES[i].equals(voiceUsed[0])) continue;
            }
            if (System.currentTimeMillis() > deadline) return null;
            try {
                byte[] cached = cache.get(text, VOICES[i], ratePitch[0], ratePitch[1]);
                if (cached != null) {
                    synchronized (this) {
                        chosen = VOICES[i];
                        sessionVoice = VOICES[i];
                        if (voiceUsed[0] == null) voiceUsed[0] = VOICES[i];
                    }
                    return cached;
                }
                byte[] got = EdgeSpeech.synth(text, VOICES[i], ATTEMPT_TIMEOUT_MS,
                        ratePitch[0], ratePitch[1]);
                if (got != null && got.length > 500) {
                    cache.put(text, VOICES[i], ratePitch[0], ratePitch[1], got);
                }
                if (got != null && got.length > 500) {
                    synchronized (this) {
                        chosen = VOICES[i];
                        sessionVoice = VOICES[i];
                        if (voiceUsed[0] == null) voiceUsed[0] = VOICES[i];
                    }
                    return got;
                }
                synchronized (this) { dead[i] = true; }
                android.util.Log.w("Nour", "voice returned no audio: " + VOICES[i]);
            } catch (EdgeSpeech.NoNetwork e) {
                networkDown[0] = true;
                android.util.Log.w("Nour", "no network for the voice: " + e.getMessage());
                return null;
            } catch (IOException e) {
                synchronized (this) {
                    dead[i] = true;
                    if (VOICES[i].equals(chosen)) chosen = null;
                }
                android.util.Log.w("Nour", "voice failed: " + VOICES[i] + " " + e.getMessage());
            }
            synchronized (this) {
                if (chosen != null) return null;   // another part already picked one
            }
        }
        return null;
    }

    /** rate and pitch per mood: the same words in a different voice. */
    private static String[] prosody(String style) {
        if (style == null) return new String[]{RATE, PITCH};
        switch (style) {
            case "excited": return new String[]{"+6%", "+3Hz"};
            case "warm": return new String[]{"+0%", "+1Hz"};
            case "tease": return new String[]{"+2%", "+2Hz"};
            case "calm": return new String[]{"-6%", "-1Hz"};
            case "serious": return new String[]{"-4%", "-2Hz"};
            default: return new String[]{RATE, PITCH};
        }
    }

    private void playSequence(byte[][] clips) {
        if (stopped) return;
        listener.onVoice(sessionVoice == null ? "?" : sessionVoice,
                clips[0] == null ? 0 : clips[0].length);
        listener.onStart();
        playAt(clips, 0, 0);
    }

    private void playAt(byte[][] clips, int index, int waits) {
        if (stopped) return;
        if (index >= clips.length) {
            listener.onDone();
            return;
        }
        if (clips[index] == null) {
            // The next piece is still being fetched; give it three seconds.
            if (waits > 50) {
                listener.onError("الصوت الأونلاين اتأخر");
                return;
            }
            ui.postDelayed(() -> playAt(clips, index, waits + 1), 60);
            return;
        }
        final int next = index + 1;
        try {
            File file = new File(context.getCacheDir(), "say-" + System.nanoTime() + ".mp3");
            FileOutputStream out = new FileOutputStream(file);
            out.write(clips[index]);
            out.close();
            player = new MediaPlayer();
            player.setDataSource(context, Uri.fromFile(file));
            player.setOnCompletionListener(mp -> {
                releasePlayer();
                file.delete();
                playAt(clips, next, 0);
            });
            player.setOnErrorListener((mp, what, extra) -> {
                releasePlayer();
                file.delete();
                listener.onError("الملف الصوتي مش بيتقرا");
                return true;
            });
            player.prepare();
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
