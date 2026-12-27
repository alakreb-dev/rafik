package com.wanis.app.voice;

import android.content.Context;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Speaking while she is still thinking.
 *
 * The old voice waited for a whole reply, synthesised it in pieces and then
 * played them. That is a recording. This plays chunk one while chunk two is still
 * being synthesised and the model is still writing chunk three: a synthesis
 * thread fills a map, a playback thread drains it in order, and the two overlap
 * so there is no gap between them.
 *
 * Stopping is instant and total: the moment his voice arrives, {@link #stop()}
 * stops the player in the same frame, empties the queue, drops what was already
 * synthesised and marks the run dead so a late clip cannot start playing after
 * he has started talking.
 */
public final class LiveVoice {

    public interface Listener {
        /** The first clip is about to play. */
        void onStart(String voice);

        /** Everything queued has been spoken. */
        void onDone();

        /** Nothing could speak at all. */
        void onError(String why);
    }

    private static final long SYNTH_TIMEOUT_MS = 8000;
    private static final long WAIT_FOR_CLIP_MS = 6000;

    private final Context context;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final LinkedBlockingQueue<String> texts = new LinkedBlockingQueue<>();
    private final ConcurrentHashMap<Integer, byte[]> ready = new ConcurrentHashMap<>();
    private final AtomicInteger synthIndex = new AtomicInteger();
    private final AtomicInteger playIndex = new AtomicInteger();
    private final AtomicBoolean running = new AtomicBoolean();
    private final AtomicBoolean started = new AtomicBoolean();
    private final CountDownLatch finished = new CountDownLatch(1);

    private volatile boolean stopped;
    private volatile String voice = "ar-EG-SalmaNeural";
    private String rate = "-8%";
    private String pitch = "-2Hz";
    private MediaPlayer player;
    private Thread synthThread;
    private Thread playThread;

    public LiveVoice(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
    }

    /** Starts a run. The style picks the prosody, exactly as a single reply did. */
    public void start(String style) {
        stop();
        stopped = false;
        started.set(false);
        texts.clear();
        ready.clear();
        synthIndex.set(0);
        playIndex.set(0);
        running.set(true);
        String[] prosody = prosody(style);
        rate = prosody[0];
        pitch = prosody[1];

        synthThread = new Thread(this::synthesise, "nour-live-synth");
        synthThread.setDaemon(true);
        synthThread.start();
        playThread = new Thread(this::play, "nour-live-play");
        playThread.setDaemon(true);
        playThread.start();
    }

    /** A speakable chunk, in order. Safe to call from any thread. */
    public void push(String chunk) {
        if (stopped || !running.get()) return;
        String text = chunk == null ? "" : chunk.trim();
        if (text.isEmpty()) return;
        texts.offer(text);
    }

    /** No more chunks are coming. The player finishes what it has and reports done. */
    public void finish() {
        running.set(false);
        // Wake the synthesis thread so it can notice the queue is closed.
        texts.offer("");
    }

    /** Instant, total. Called the moment he starts talking. */
    public void stop() {
        stopped = true;
        running.set(false);
        texts.clear();
        ready.clear();
        MediaPlayer current = player;
        player = null;
        if (current != null) {
            try {
                current.stop();
            } catch (RuntimeException ignored) {
                // already finished
            }
            try {
                current.release();
            } catch (RuntimeException ignored) {
                // already released
            }
        }
        finished.countDown();
    }

    // ------------------------------------------------------------- the threads

    private void synthesise() {
        while (!stopped) {
            String text;
            try {
                text = texts.poll(250, TimeUnit.MILLISECONDS);
            } catch (InterruptedException interrupted) {
                return;
            }
            if (text == null) {
                if (!running.get() && texts.isEmpty()) return;
                continue;
            }
            if (text.isEmpty()) {
                if (!running.get()) return;
                continue;
            }
            int index = synthIndex.getAndIncrement();
            try {
                byte[] audio = EdgeSpeech.synth(text, voice, (int) SYNTH_TIMEOUT_MS, rate, pitch);
                if (audio != null && audio.length > 0) {
                    ready.put(index, audio);
                } else if (index == 0) {
                    ui.post(() -> listener.onError("الصوت الأونلاين مش عارف يشتغل"));
                    return;
                }
            } catch (Throwable broken) {
                if (index == 0) {
                    ui.post(() -> listener.onError(String.valueOf(broken.getMessage())));
                    return;
                }
            }
        }
    }

    private void play() {
        while (!stopped) {
            int index = playIndex.get();
            byte[] clip = ready.remove(index);
            if (clip == null) {
                if (!running.get() && texts.isEmpty() && ready.isEmpty()) {
                    ui.post(() -> {
                        if (!stopped) listener.onDone();
                    });
                    return;
                }
                try {
                    Thread.sleep(20);
                } catch (InterruptedException interrupted) {
                    return;
                }
                continue;
            }
            playIndex.incrementAndGet();
            if (!started.getAndSet(true)) {
                ui.post(() -> {
                    if (!stopped) listener.onStart(voice);
                });
            }
            playBlocking(clip);
        }
    }

    /** Plays one clip and waits for it, so the next one starts on its heels. */
    private void playBlocking(byte[] clip) {
        if (stopped) return;
        final CountDownLatch done = new CountDownLatch(1);
        ui.post(() -> {
            if (stopped) {
                done.countDown();
                return;
            }
            File file = null;
            try {
                file = new File(context.getCacheDir(), "live-" + System.nanoTime() + ".mp3");
                FileOutputStream out = new FileOutputStream(file);
                out.write(clip);
                out.close();
                MediaPlayer mp = new MediaPlayer();
                player = mp;
                final File playing = file;
                mp.setDataSource(context, Uri.fromFile(playing));
                mp.setOnCompletionListener(completed -> {
                    try {
                        completed.release();
                    } catch (RuntimeException ignored) {
                        // already released
                    }
                    if (player == completed) player = null;
                    playing.delete();
                    done.countDown();
                });
                mp.setOnErrorListener((broken, what, extra) -> {
                    try {
                        broken.release();
                    } catch (RuntimeException ignored) {
                        // already released
                    }
                    if (player == broken) player = null;
                    playing.delete();
                    done.countDown();
                    return true;
                });
                mp.prepare();
                mp.start();
            } catch (Throwable broken) {
                if (file != null) file.delete();
                done.countDown();
            }
        });
        try {
            done.await(WAIT_FOR_CLIP_MS, TimeUnit.MILLISECONDS);
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    private static String[] prosody(String style) {
        if (style == null) return new String[]{"-8%", "-2Hz"};
        switch (style) {
            case "excited": return new String[]{"+6%", "+1Hz"};
            case "warm": return new String[]{"+0%", "-1Hz"};
            case "tease": return new String[]{"+2%", "+0Hz"};
            case "calm": return new String[]{"-6%", "-2Hz"};
            case "serious": return new String[]{"-4%", "-3Hz"};
            default: return new String[]{"-8%", "-2Hz"};
        }
    }
}
