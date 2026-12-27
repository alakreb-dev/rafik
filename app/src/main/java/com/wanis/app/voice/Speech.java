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
    private String currentText = null;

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
                if (currentText != null && !fellBack) {
                    fellBack = true;
                    speaking = false;
                    phone.speak(currentText);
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

    private void startSpeaking(String which) {
        speaking = true;
        listener.onStart();
        if ("phone".equals(which)) listener.onVoice("phone");
    }

    private void finishSpeaking() {
        if (!speaking) return;
        speaking = false;
        currentText = null;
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
        if (text == null || text.trim().isEmpty()) return;
        currentText = text;
        fellBack = false;
        speaking = false;
        if (online()) {
            neural.speak(text);
        } else {
            listener.onVoice("phone:offline");
            phone.speak(text);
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
        neural.stop();
        phone.stop();
        if (speaking) {
            speaking = false;
            listener.onDone();
        }
        currentText = null;
    }

    public void shutdown() {
        neural.shutdown();
        phone.shutdown();
    }
}
