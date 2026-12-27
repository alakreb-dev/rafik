package com.wanis.app.voice;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTrack;
import android.media.MediaRecorder;
import android.os.Handler;
import android.os.Looper;
import android.util.Base64;
import android.util.Log;

import com.wanis.app.link.Nxb;

import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One continuous conversation: the microphone opens once and never closes while
 * she is awake.
 *
 * This is the Gemini live session - a websocket that takes 16 kHz PCM in and
 * sends 24 kHz PCM back - and it is the whole reason the recogniser is gone. There
 * is no per-turn session, no final result, no restart, no start tone, and no gap
 * where his speech is lost. He talks, she answers, he interrupts her, she stops
 * mid-word because the server says she was interrupted, and the microphone is
 * still the same microphone that was open when the conversation began.
 *
 * The session legitimately ends in exactly two places: he closes the app, or she
 * goes back to sleep. Everything else is inside it.
 */
public final class LiveSession {

    public interface Listener {
        /** The server accepted the setup: audio can flow. */
        void onReady();

        /** What the server heard, when it reports it. */
        void onHeard(String text);

        /** What she is saying, as text, when the server reports it. */
        void onSaying(String text);

        /** 0..1, from the audio actually playing, for the mouth. */
        void onLevel(float level);

        /** She was interrupted, or the session ended. */
        void onInterrupted();

        void onClosed(String why);
    }

    private static final String TAG = "NourLive";
    static final String HOST = "generativelanguage.googleapis.com";
    /**
     * The speech-to-speech model, verified against his key: it opened a real
     * session and returned setupComplete. The older
     * `models/gemini-2.0-flash-exp` is NOT in this key's model list - it fails on
     * the first connect - and `models/gemini-3.8-live` is the documented second
     * choice if this one ever refuses. There is no retry ladder: one fallback, to
     * the 1.8.1 streaming path, is enough.
     */
    static final String MODEL = "models/gemini-2.5-flash-native-audio-latest";
    private static final String PATH =
            "/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=";
    private static final int IN_RATE = 16000;
    private static final int OUT_RATE = 24000;
    private static final int FRAME_SAMPLES = 640;      // 40 ms at 16 kHz
    private static final int CONNECT_TIMEOUT_MS = 8000;

    private final Context context;
    private final String key;
    private final String persona;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());
    private final AtomicBoolean open = new AtomicBoolean();

    private EdgeSocket socket;
    private AudioRecord recorder;
    private AudioTrack track;
    private Thread micThread;
    private Thread earThread;

    public LiveSession(Context context, String key, String persona, Listener listener) {
        this.context = context.getApplicationContext();
        this.key = key == null ? "" : key.trim();
        this.persona = persona == null ? "" : persona;
        this.listener = listener;
    }

    public boolean isOpen() {
        return open.get();
    }

    /** Connects and sends the setup. The session is not usable until onReady. */
    public boolean open() {
        if (open.get()) return true;
        if (key.isEmpty()) {
            listener.onClosed("مفيش مفتاح للجلسة الحية");
            return false;
        }
        try {
            socket = EdgeSocket.open(HOST, PATH + key, "https://" + HOST, CONNECT_TIMEOUT_MS);
            socket.sendText(setup());
            open.set(true);
            earThread = new Thread(this::listenToServer, "nour-live-ear");
            earThread.setDaemon(true);
            earThread.start();
            return true;
        } catch (Throwable failed) {
            Log.w(TAG, "live session refused: " + failed.getMessage());
            close();
            listener.onClosed(String.valueOf(failed.getMessage()));
            return false;
        }
    }

    /** Ends the conversation. Safe to call twice. */
    public void close() {
        open.set(false);
        stopMic();
        stopTrack();
        if (socket != null) {
            try {
                socket.close();
            } catch (Throwable ignored) {
                // already gone
            }
            socket = null;
        }
    }

    // ------------------------------------------------------------------- setup

    private String setup() {
        Map<String, Object> setup = new LinkedHashMap<>();
        setup.put("model", MODEL);
        Map<String, Object> generation = new LinkedHashMap<>();
        // Stated explicitly: one of the live models on this key closes with 1007
        // ("the requested combination of response modalities (TEXT) is not
        // supported") unless AUDIO is asked for by name.
        generation.put("responseModalities", List.of("AUDIO"));
        Map<String, Object> speech = new LinkedHashMap<>();
        Map<String, Object> voice = new LinkedHashMap<>();
        voice.put("name", "Aoede");                 // a warm female voice
        speech.put("voiceConfig", Map.of("prebuiltVoiceConfig", voice));
        generation.put("speechConfig", speech);
        setup.put("generationConfig", generation);

        Map<String, Object> instruction = new LinkedHashMap<>();
        instruction.put("parts", List.of(Map.of("text", persona)));
        setup.put("systemInstruction", instruction);

        // Let the server decide when he has started and stopped talking, so she
        // stops the moment he speaks instead of after a silence timer.
        Map<String, Object> realtime = new LinkedHashMap<>();
        Map<String, Object> activity = new LinkedHashMap<>();
        activity.put("disabled", false);
        realtime.put("automaticActivityDetection", activity);
        setup.put("realtimeInputConfig", realtime);

        // Text of what he said and what she said, for the log line and for any
        // on-screen text later. Models that do not offer it simply ignore the
        // fields; the session still opens.
        setup.put("inputAudioTranscription", Map.of());
        setup.put("outputAudioTranscription", Map.of());

        return Nxb.write(Map.of("setup", setup));
    }

    // ------------------------------------------------------------- to the server

    private void startMic() {
        if (recorder != null) return;
        int minimum = AudioRecord.getMinBufferSize(IN_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
        recorder = new AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, IN_RATE,
                AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                Math.max(minimum, FRAME_SAMPLES * 4));
        if (recorder.getState() != AudioRecord.STATE_INITIALIZED) {
            recorder = null;
            listener.onClosed("المايك مش راضي يفتح");
            return;
        }
        recorder.startRecording();
        micThread = new Thread(() -> {
            short[] frame = new short[FRAME_SAMPLES];
            byte[] bytes = new byte[FRAME_SAMPLES * 2];
            while (open.get() && recorder != null) {
                int read = recorder.read(frame, 0, frame.length);
                if (read <= 0) continue;
                for (int i = 0; i < read; i++) {
                    bytes[i * 2] = (byte) (frame[i] & 0xFF);
                    bytes[i * 2 + 1] = (byte) ((frame[i] >> 8) & 0xFF);
                }
                String data = Base64.encodeToString(bytes, 0, read * 2, Base64.NO_WRAP);
                Map<String, Object> chunk = new LinkedHashMap<>();
                chunk.put("mimeType", "audio/pcm;rate=" + IN_RATE);
                chunk.put("data", data);
                String message = Nxb.write(Map.of("realtimeInput",
                        Map.of("mediaChunks", List.of(chunk))));
                try {
                    if (socket != null) socket.sendText(message);
                } catch (IOException gone) {
                    Log.w(TAG, "live: send failed", gone);
                    ui.post(() -> {
                        close();
                        listener.onClosed("الوصلة اتقطعت");
                    });
                    return;
                }
            }
        }, "nour-live-mic");
        micThread.setDaemon(true);
        micThread.start();
    }

    private void stopMic() {
        AudioRecord current = recorder;
        recorder = null;
        if (current != null) {
            try {
                current.stop();
            } catch (Throwable ignored) {
                // already stopped
            }
            current.release();
        }
    }

    // ------------------------------------------------------------ from the server

    @SuppressWarnings("unchecked")
    private void listenToServer() {
        while (open.get()) {
            EdgeSocket.Frame frame;
            try {
                frame = socket == null ? null : socket.readMessage();
            } catch (Throwable gone) {
                if (open.get()) ui.post(() -> {
                    close();
                    listener.onClosed("الجلسة قفلت");
                });
                return;
            }
            if (frame == null) {
                if (open.get()) ui.post(() -> {
                    close();
                    listener.onClosed("الجلسة قفلت");
                });
                return;
            }
            if (frame.opcode != EdgeSocket.OP_TEXT && frame.opcode != EdgeSocket.OP_BINARY) continue;
            Map<String, Object> message;
            try {
                message = Nxb.parse(frame.data);
            } catch (RuntimeException notControl) {
                continue;
            }
            if (message.containsKey("setupComplete")) {
                ui.post(() -> {
                    startTrack();
                    listener.onReady();
                    startMic();
                });
                continue;
            }
            Object server = message.get("serverContent");
            if (!(server instanceof Map)) continue;
            Map<String, Object> content = (Map<String, Object>) server;
            if (Boolean.TRUE.equals(content.get("interrupted"))) {
                ui.post(() -> {
                    flushTrack();
                    listener.onInterrupted();
                });
            }
            Object turn = content.get("modelTurn");
            if (turn instanceof Map) {
                Object parts = ((Map<String, Object>) turn).get("parts");
                if (parts instanceof List) {
                    for (Object part : (List<Object>) parts) {
                        if (!(part instanceof Map)) continue;
                        Object inline = ((Map<String, Object>) part).get("inlineData");
                        if (!(inline instanceof Map)) continue;
                        Object data = ((Map<String, Object>) inline).get("data");
                        if (data instanceof String) writeAudio((String) data);
                    }
                }
            }
            Object heard = content.get("inputTranscription");
            if (heard instanceof Map) {
                Object text = ((Map<String, Object>) heard).get("text");
                if (text instanceof String && !((String) text).trim().isEmpty()) {
                    ui.post(() -> listener.onHeard((String) text));
                }
            }
            Object saying = content.get("outputTranscription");
            if (saying instanceof Map) {
                Object text = ((Map<String, Object>) saying).get("text");
                if (text instanceof String && !((String) text).trim().isEmpty()) {
                    ui.post(() -> listener.onSaying((String) text));
                }
            }
        }
    }

    // ------------------------------------------------------------------ playback

    private void startTrack() {
        if (track != null) return;
        int minimum = AudioTrack.getMinBufferSize(OUT_RATE,
                AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        track = new AudioTrack.Builder()
                .setAudioAttributes(new AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build())
                .setAudioFormat(new AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(OUT_RATE)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setBufferSizeInBytes(Math.max(minimum, OUT_RATE / 2))
                .setTransferMode(AudioTrack.MODE_STREAM)
                .build();
        track.play();
    }

    private void writeAudio(String base64) {
        AudioTrack current = track;
        if (current == null) return;
        try {
            byte[] pcm = Base64.decode(base64, Base64.NO_WRAP);
            current.write(pcm, 0, pcm.length);
            float level = 0;
            for (int i = 0; i + 1 < pcm.length; i += 2) {
                short sample = (short) ((pcm[i] & 0xFF) | (pcm[i + 1] << 8));
                level = Math.max(level, Math.abs(sample) / 32768f);
            }
            final float reported = level;
            ui.post(() -> listener.onLevel(reported));
        } catch (Throwable broken) {
            Log.w(TAG, "live: could not write audio", broken);
        }
    }

    /** Barge-in: drop everything queued in the same frame the server says so. */
    private void flushTrack() {
        AudioTrack current = track;
        if (current == null) return;
        try {
            current.pause();
            current.flush();
            current.play();
        } catch (Throwable ignored) {
            // the track was already gone
        }
    }

    private void stopTrack() {
        AudioTrack current = track;
        track = null;
        if (current != null) {
            try {
                current.pause();
                current.flush();
            } catch (Throwable ignored) {
                // already stopped
            }
            current.release();
        }
    }
}
