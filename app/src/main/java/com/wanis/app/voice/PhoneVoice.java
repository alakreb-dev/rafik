package com.wanis.app.voice;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.speech.tts.TextToSpeech;
import android.speech.tts.UtteranceProgressListener;

import java.util.Locale;
import java.util.Set;

/**
 * The voice that always exists: the phone's own engine.
 *
 * It is the fallback, not the product. On his Redmi it has no Egyptian voice at
 * all, which is what "الصوت مش حلو" was about, so it is used when there is no
 * network or the neural voice failed - and when it has no Arabic at all, it says
 * so once instead of pretending.
 */
public final class PhoneVoice {

    public interface Listener {
        void onStart();
        void onDone();
        void onError(String why);
        /** Which voice was chosen, and whether it is Arabic at all. */
        void onVoiceChosen(String localeTag, boolean arabicAvailable);
    }

    private final Context context;
    private final Listener listener;
    private final Handler ui = new Handler(Looper.getMainLooper());

    private TextToSpeech tts;
    private boolean ready = false;
    private String currentUtterance = null;
    private int partsLeft = 0;
    private String languageTag = "ar-EG";
    private boolean reported = false;

    /**
     * Both error forms are overridden on purpose. `onError(String)` is deprecated
     * but still abstract in the platform class, so leaving it out does not
     * compile - javac says so, which is how this was settled. The two-argument
     * form is the one the engine calls.
     */
    @SuppressWarnings("deprecation")
    private final UtteranceProgressListener progress = new UtteranceProgressListener() {
        @Override public void onStart(String id) { }

        @Override public void onDone(String id) { finish(id); }

        @Override public void onError(String id) { finish(id); }

        @Override public void onError(String id, int errorCode) {
            android.util.Log.w("Nour", "phone voice error " + errorCode + " on " + id);
            finish(id);
        }
    };

    public PhoneVoice(Context context, Listener listener) {
        this.context = context.getApplicationContext();
        this.listener = listener;
        this.tts = new TextToSpeech(this.context, status -> {
            ready = status == TextToSpeech.SUCCESS;
            if (ready) {
                tts.setOnUtteranceProgressListener(progress);
                chooseVoice(languageTag);
            }
        });
    }

    public boolean isReady() {
        return ready;
    }

    public void setLanguage(String tag) {
        this.languageTag = tag;
        if (ready) chooseVoice(tag);
    }

    private void chooseVoice(String tag) {
        int result = tts.setLanguage(Locale.forLanguageTag(tag));
        Set<Locale> available = tts.getAvailableLanguages();
        String chosen = "default";
        boolean arabic = false;
        if (available != null && !available.isEmpty()) {
            Locale exact = null, any = null;
            for (Locale l : available) {
                String t = l.toLanguageTag().toLowerCase(Locale.ROOT);
                if (t.equals("ar-eg")) exact = l;
                else if (any == null && t.startsWith("ar")) any = l;
            }
            if (exact != null) { tts.setLanguage(exact); chosen = "ar-EG"; arabic = true; }
            else if (any != null) { tts.setLanguage(any); chosen = any.toLanguageTag(); arabic = true; }
        }
        tts.setSpeechRate(0.92f);
        tts.setPitch(1.0f);
        boolean missing = result == TextToSpeech.LANG_MISSING_DATA
                || result == TextToSpeech.LANG_NOT_SUPPORTED;
        if (!reported) {
            reported = true;
            listener.onVoiceChosen(chosen, arabic && !missing);
        }
    }

    public void speak(String text) {
        speakParts(new String[]{text});
    }

    /**
     * Several pieces, queued in order: the engine keeps them back to back, which
     * is what makes the pause after an opening line a pause rather than a comma.
     */
    public void speakParts(String[] parts) {
        if (!ready || parts == null || parts.length == 0
                || parts[0] == null || parts[0].trim().isEmpty()) {
            listener.onError("مفيش صوت على الجهاز");
            return;
        }
        String base = "phone-" + System.currentTimeMillis();
        currentUtterance = base;
        partsLeft = parts.length;
        listener.onStart();
        for (int i = 0; i < parts.length; i++) {
            if (parts[i] == null || parts[i].trim().isEmpty()) { partsLeft--; continue; }
            int queue = i == 0 ? TextToSpeech.QUEUE_FLUSH : TextToSpeech.QUEUE_ADD;
            int started = tts.speak(parts[i], queue, null, base + "-" + i);
            if (started == TextToSpeech.ERROR) {
                currentUtterance = null;
                listener.onError("الصوت رفض الكلام");
                return;
            }
        }
        if (partsLeft <= 0) {
            currentUtterance = null;
            listener.onDone();
        }
    }

    private void finish(String id) {
        if (id != null && currentUtterance != null && !id.startsWith(currentUtterance)) return;
        partsLeft--;
        if (partsLeft > 0) return;
        currentUtterance = null;
        ui.post(listener::onDone);
    }

    public void stop() {
        currentUtterance = null;
        if (ready) tts.stop();
    }

    public void shutdown() {
        if (tts != null) {
            tts.stop();
            tts.shutdown();
            tts = null;
        }
        ready = false;
    }
}
