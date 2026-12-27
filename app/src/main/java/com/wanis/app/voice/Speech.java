package com.wanis.app.voice;

import android.content.Context;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;

/**
 * Which voice speaks, and what happens when the network is not there.
 *
 * Primary: the free neural Egyptian voice (NeuralVoice). Fallback: the phone's
 * own engine (PhoneVoice), which works with no network at all. If the neural
 * path fails for any reason, the same sentence is spoken by the phone engine
 * rather than dropped - he should never get silence because a socket closed.
 *
 * The rule the app is built on: with no network, everything local still works.
 * Alarms, reminders, the face and the phone voice do not depend on this class
 * succeeding.
 */
public final class Speech {

    public interface Listener {
        void onStart();
        void onDone();
        /** Nothing could speak at all. */
        void onError(String why);
        /** Which voice actually spoke: "online:ar-EG-SalmaNeural" or "phone". */
        void onVoice(String which);
        /** The phone has no Arabic voice at all, once. */
        void onNoArabicVoice();
    }

    private final Context context;
    private final Listener listener;
    private final PhoneVoice phone;
    private final NeuralVoice neural;

    private String language = "ar-EG";
    private boolean speaking = false;
    private boolean fellBack = false;
    private String[] currentParts = null;
    /** The streaming voice, while a reply is being written and spoken at once. */
    private LiveVoice live;
    private final StringBuilder liveText = new StringBuilder();

    public Speech(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;

        this.phone = new PhoneVoice(this.context, new PhoneVoice.Listener() {
            @Override public void onStart() { startSpeaking("phone"); }

            @Override public void onDone() { finishSpeaking(); }

            @Override public void onError(String why) {
                finishSpeaking();
                if (!speaking) listener.onError(why);
            }

            @Override public void onVoiceChosen(String tag, boolean arabicAvailable) {
                if (!arabicAvailable) listener.onNoArabicVoice();
            }
        });

        this.neural = new NeuralVoice(this.context, new NeuralVoice.Listener() {
            @Override public void onStart() { startSpeaking("online"); }

            @Override public void onDone() { finishSpeaking(); }

            @Override public void onError(String why) {
                // The online voice failed: say the same thing with the phone.
                if (currentParts != null && !fellBack) {
                    fellBack = true;
                    speaking = false;
                    phone.speakParts(currentParts);
                    return;
                }
                finishSpeaking();
                listener.onError(why);
            }

            @Override public void onVoice(String voice, int bytes) {
                listener.onVoice("online:" + voice);
            }
        });
    }

    // ------------------------------------------------------------------ live

    /** Starts speaking a reply that is still being written. False when offline. */
    public boolean beginLive(String style) {
        if (!online()) {
            listener.onVoice("phone:offline");
            return false;
        }
        stop();
        liveText.setLength(0);
        fellBack = false;
        live = new LiveVoice(context, new LiveVoice.Listener() {
            @Override public void onStart(String voice) { startSpeaking("online"); }

            @Override public void onDone() { finishSpeaking(); }

            @Override public void onError(String why) {
                // The websocket failed before she said anything: the phone says it
                // instead, so a dead socket never leaves him with silence.
                String said = liveText.toString().trim();
                if (!said.isEmpty() && !fellBack) {
                    fellBack = true;
                    speaking = false;
                    phone.speakParts(sentences(said));
                    return;
                }
                finishSpeaking();
                listener.onError(why);
            }
        });
        live.start(style);
        return true;
    }

    public void pushLive(String chunk) {
        if (chunk == null || chunk.trim().isEmpty()) return;
        liveText.append(chunk).append(' ');
        if (live != null) live.push(chunk);
    }

    public void endLive() {
        if (live != null) live.finish();
    }

    /** Barge-in, or a turn that failed: everything stops now. */
    public void abortLive() {
        if (live != null) {
            live.stop();
            live = null;
        }
        finishSpeaking();
    }

    private void startSpeaking(String which) {
        speaking = true;
        listener.onStart();
        if ("phone".equals(which)) listener.onVoice("phone");
    }

    private void finishSpeaking() {
        if (!speaking) return;
        speaking = false;
        currentParts = null;
        listener.onDone();
    }

    private boolean online() {
        try {
            ConnectivityManager cm =
                    (ConnectivityManager) context.getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm == null) return false;
            Network network = cm.getActiveNetwork();
            if (network == null) return false;
            NetworkCapabilities caps = cm.getNetworkCapabilities(network);
            return caps != null && caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        } catch (RuntimeException e) {
            return false;
        }
    }

    /** Speaks, choosing the best voice this moment allows. */
    public void speak(String text) {
        speak(text, "normal");
    }

    public void speak(String text, String style) {
        if (text == null || text.trim().isEmpty()) return;
        speakParts(sentences(text), style);
    }

    /**
     * One reply, split so she starts speaking after the first sentence instead of
     * waiting for the whole thing to be synthesised. Short pieces are merged and
     * long ones are broken at a comma, because a two-word clip costs a round trip
     * and a forty-word clip delays the first word.
     */
    public static String[] sentences(String text) {
        String clean = text.trim();
        if (clean.isEmpty()) return new String[0];
        java.util.List<String> parts = new java.util.ArrayList<>();
        StringBuilder current = new StringBuilder();
        for (int i = 0; i < clean.length(); i++) {
            char c = clean.charAt(i);
            current.append(c);
            boolean end = c == '.' || c == '!' || c == '؟' || c == '?' || c == '\n';
            boolean longEnough = current.length() >= 90
                    && (c == '،' || c == ',' || c == ' ');
            if ((end && current.toString().trim().length() >= 12) || longEnough) {
                parts.add(current.toString().trim());
                current.setLength(0);
            }
        }
        if (current.toString().trim().length() > 0) parts.add(current.toString().trim());
        return parts.toArray(new String[0]);
    }

    /**
     * Several pieces in one reply: the pause after an opening line, and the tone
     * the expression asked for. The phone engine queues them; the neural one
     * fetches each and plays them back to back.
     */
    public void speakParts(String[] parts, String style) {
        if (parts == null || parts.length == 0) return;
        currentParts = parts;
        fellBack = false;
        speaking = false;
        if (online()) {
            neural.speak(parts, style);
        } else {
            listener.onVoice("phone:offline");
            phone.speakParts(parts);
        }
    }

    public void setLanguage(String tag) {
        this.language = tag;
        phone.setLanguage(tag);
    }

    public String language() {
        return language;
    }

    public void stop() {
        if (live != null) {
            live.stop();
            live = null;
        }
        neural.stop();
        phone.stop();
        if (speaking) {
            speaking = false;
            listener.onDone();
        }
        currentParts = null;
    }

    public void shutdown() {
        neural.shutdown();
        phone.shutdown();
    }
}
