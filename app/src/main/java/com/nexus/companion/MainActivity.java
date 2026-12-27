package com.nexus.companion;

import android.Manifest;
import android.app.Activity;
import android.app.AlarmManager;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.Settings;
import android.speech.RecognitionListener;
import android.speech.RecognizerIntent;
import android.speech.SpeechRecognizer;
import android.speech.tts.TextToSpeech;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import com.nexus.companion.schedule.ReminderScheduler;
import com.nexus.companion.schedule.ReminderStore;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;

/**
 * The shell: the face and the conversation live in the web assets, and this class
 * gives them the three things a web page cannot do on Android - the microphone,
 * a voice, and alarms the operating system will deliver with the app closed.
 *
 * The page never depends on this bridge existing; when it is missing (a plain
 * browser) it falls back to the browser's own speech. When it is present, the
 * bridge wins, because Android's recogniser and TTS are the ones that work with
 * the app in the background.
 */
public class MainActivity extends Activity {

    private WebView web;
    private TextToSpeech tts;
    private boolean ttsReady = false;
    private SpeechRecognizer recognizer;
    private ReminderStore store;
    private ReminderScheduler scheduler;
    private String lang = "ar-EG";
    private final Handler ui = new Handler(Looper.getMainLooper());

    private static final String ORIGIN = "https://appassets.local";
    private static final int REQ_MIC = 41;
    private static final int REQ_NOTIF = 42;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        store = new ReminderStore(this);
        scheduler = new ReminderScheduler(this);
        scheduler.ensureChannel();

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);

        web = new WebView(this);
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);          // the page keeps its memory in localStorage
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setAllowFileAccess(true);
        web.setWebViewClient(new AssetClient());
        web.addJavascriptInterface(new Bridge(), "AndroidBridge");
        // A real https origin, not file://. Android's WebView refuses ES modules
        // from file:// (opaque origin), which is what produced the black screen.
        web.loadUrl(ORIGIN + "/index.html");
        root.addView(web, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f));

        setContentView(root);
        goImmersive();

        tts = new TextToSpeech(this, status -> {
            ttsReady = status == TextToSpeech.SUCCESS;
            if (ttsReady) applyTtsLanguage(lang);
        });

        askInOrder();
        reportMissed();
        scheduler.rescheduleAll();
    }

    /**
     * Serves assets/ under a virtual https origin. Modules, localStorage and
     * fetch then behave exactly as they do in Chrome over http, which is the
     * only environment the page had ever been tested in.
     */
    private class AssetClient extends WebViewClient {
        private final HashMap<String, String> types = new HashMap<>();

        AssetClient() {
            types.put("html", "text/html; charset=utf-8");
            types.put("js", "text/javascript; charset=utf-8");
            types.put("mjs", "text/javascript; charset=utf-8");
            types.put("css", "text/css; charset=utf-8");
            types.put("json", "application/json; charset=utf-8");
            types.put("webmanifest", "application/manifest+json; charset=utf-8");
            types.put("svg", "image/svg+xml");
            types.put("png", "image/png");
        }

        @Override
        public WebResourceResponse shouldInterceptRequest(WebView view, WebResourceRequest request) {
            String url = request.getUrl().toString();
            if (!url.startsWith(ORIGIN)) return null;
            String path = url.substring(ORIGIN.length());
            if (path.isEmpty() || path.equals("/")) path = "/index.html";
            if (path.contains("..")) return null;
            String asset = "www" + path;      // assets/www/...
            try {
                InputStream stream = getAssets().open(asset);
                String ext = path.substring(path.lastIndexOf('.') + 1).toLowerCase(Locale.ROOT);
                String mime = types.containsKey(ext) ? types.get(ext) : "application/octet-stream";
                HashMap<String, String> headers = new HashMap<>();
                headers.put("Cache-Control", "no-store");
                return new WebResourceResponse(mime, "utf-8", 200, "OK", headers, stream);
            } catch (IOException e) {
                return new WebResourceResponse("text/plain", "utf-8", 404, "Not Found",
                        new HashMap<>(), new ByteArrayInputStream(new byte[0]));
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request,
                                    android.webkit.WebResourceError error) {
            if (request.isForMainFrame()) showFailure("مقدرتش أفتح الشاشة. اقفل التطبيق وافتحه تاني.");
        }

        @Override
        public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                        WebResourceResponse response) {
            if (request.isForMainFrame()) {
                showFailure("فيه ملف ناقص في التطبيق (" + response.getStatusCode() + ").");
            }
        }
    }

    /** Never a black screen: if the page cannot start, say so in Arabic. */
    private void showFailure(String message) {
        runOnUiThread(() -> {
            TextView label = new TextView(this);
            label.setText(message + "\n\nلو ده اتكرر، ابعتلي صورة الشاشة دي.");
            label.setTextSize(18);
            label.setTextColor(0xFFFFD9A8);
            label.setGravity(android.view.Gravity.CENTER);
            label.setPadding(48, 48, 48, 48);
            setContentView(label);
        });
    }

    /** The face is the whole screen: no status bar, no navigation bar. A swipe brings them back. */
    private void goImmersive() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                        | View.SYSTEM_UI_FLAG_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN
                        | View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION
                        | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (hasFocus) goImmersive();
    }

    // ------------------------------------------------------------ permissions

    /**
     * Asked in the order that makes sense to a person: the thing that makes a
     * reminder ring, then the thing that shows it, then the microphone.
     */
    private void askInOrder() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !scheduler.canScheduleExact()) {
            new AlertDialog.Builder(this)
                    .setTitle("التذكير في وقته")
                    .setMessage("محتاج إذن \"المنبهات والتذكيرات\" عشان التذكير يجي في وقته وانا مقفول. "
                            + "من غيره هفضل فاكر التذكير، بس ممكن يتأخر.")
                    .setPositiveButton("افتح الإعدادات", (d, w) -> {
                        Intent i = scheduler.exactAlarmSettingsIntent();
                        if (i != null) startActivity(i);
                    })
                    .setNegativeButton("بعدين", (d, w) -> askNotifications())
                    .show();
            return;
        }
        askNotifications();
    }

    private void askNotifications() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this)
                    .setTitle("الإشعارات")
                    .setMessage("من غير الإشعارات التذكير هيحصل ومش هتشوفه. أسمح بيهم؟")
                    .setPositiveButton("تمام", (d, w) ->
                            requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, REQ_NOTIF))
                    .setNegativeButton("لا", (d, w) -> askMic())
                    .show();
            return;
        }
        askMic();
    }

    private void askMic() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            new AlertDialog.Builder(this)
                    .setTitle("المايك")
                    .setMessage("عشان تسمعك. من غيره تقدر تكتب بس.")
                    .setPositiveButton("تمام", (d, w) ->
                            requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC))
                    .setNegativeButton("لا", (d, w) -> { })
                    .show();
        }
    }

    /** MIUI kills background apps unless these two are set; no dialog covers them. */
    private void showMiuiScreen() {
        new AlertDialog.Builder(this)
                .setTitle(R.string.miui_title)
                .setMessage(getString(R.string.miui_body) + "\n\n"
                        + getString(R.string.miui_step1) + "\n\n" + getString(R.string.miui_step2))
                .setPositiveButton(R.string.miui_open, (d, w) -> {
                    Intent i = new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                            Uri.parse("package:" + getPackageName()));
                    startActivity(i);
                })
                .setNegativeButton(R.string.miui_done, (d, w) -> { })
                .show();
    }

    private void reportMissed() {
        List<ReminderStore.Reminder> missed = store.markMissed();
        if (missed.isEmpty()) return;
        StringBuilder sb = new StringBuilder();
        for (ReminderStore.Reminder r : missed) sb.append("• ").append(r.text).append("\n");
        new AlertDialog.Builder(this)
                .setTitle("تذكيرات فاتت وانت مش فاتح")
                .setMessage(sb.toString())
                .setPositiveButton("تمام", null)
                .show();
    }

    // ------------------------------------------------------------------ voice

    private void applyTtsLanguage(String tag) {
        if (!ttsReady) return;
        String[] parts = tag.split("-");
        Locale locale = parts.length > 1 ? new Locale(parts[0], parts[1]) : new Locale(parts[0]);
        int res = tts.setLanguage(locale);
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            // Say so instead of speaking Egyptian text with an English voice.
            callJs("companion.voiceFallback('" + tag + "')");
        }
    }

    private void startListening() {
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            callJs("companion.onSpeechError('المايك مش مسموح')");
            return;
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            callJs("companion.onSpeechError('الجهاز مفيهوش خدمة استماع')");
            return;
        }
        if (recognizer == null) {
            recognizer = SpeechRecognizer.createSpeechRecognizer(this);
            recognizer.setRecognitionListener(new RecognitionListener() {
                public void onReadyForSpeech(Bundle b) { }
                public void onBeginningOfSpeech() { }
                public void onRmsChanged(float v) { }
                public void onBufferReceived(byte[] b) { }
                public void onEndOfSpeech() { }
                public void onError(int error) {
                    callJs("companion.onSpeechError('" + error + "')");
                }
                public void onResults(Bundle results) {
                    ArrayList<String> texts = results.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION);
                    if (texts != null && !texts.isEmpty()) {
                        callJs("companion.onSpeechResult(" + quote(texts.get(0)) + ")");
                    }
                }
                public void onPartialResults(Bundle partial) { }
                public void onEvent(int type, Bundle params) { }
            });
        }
        Intent i = new Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM);
        i.putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang);
        i.putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true);
        recognizer.startListening(i);
    }

    private void speak(String text) {
        if (!ttsReady) { callJs("companion.onSpeechEnd()"); return; }
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, "rafik");
        // The page needs to know when to stop animating the mouth.
        ui.postDelayed(() -> callJs("companion.onSpeechEnd()"), Math.max(1200, text.length() * 90L));
    }

    private void callJs(String js) {
        ui.post(() -> web.evaluateJavascript(js, null));
    }

    private static String quote(String s) {
        return "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", " ") + "\"";
    }

    // ----------------------------------------------------------------- bridge

    public class Bridge {
        @JavascriptInterface
        public void speak(String text) { MainActivity.this.speak(text); }

        @JavascriptInterface
        public void listen() { ui.post(MainActivity.this::startListening); }

        @JavascriptInterface
        public void stopListening() {
            ui.post(() -> { if (recognizer != null) recognizer.stopListening(); });
        }

        @JavascriptInterface
        public void setLanguage(String tag) {
            lang = tag;
            ui.post(() -> applyTtsLanguage(tag));
        }

        @JavascriptInterface
        public String scheduleReminder(String text, String resolved, long dueAtMillis) {
            String id = "r" + System.currentTimeMillis();
            ReminderStore.Reminder r = store.add(id, text, resolved, dueAtMillis);
            ReminderScheduler.Result result = scheduler.schedule(r);
            return result.name();
        }

        @JavascriptInterface
        public boolean cancelReminder(String id) {
            scheduler.cancel(id);
            return true;
        }

        @JavascriptInterface
        public String upcoming() {
            List<ReminderStore.Reminder> rows = store.upcoming();
            StringBuilder sb = new StringBuilder("[");
            for (int i = 0; i < rows.size(); i++) {
                ReminderStore.Reminder r = rows.get(i);
                if (i > 0) sb.append(",");
                sb.append("{\"id\":\"").append(r.id).append("\",\"text\":")
                        .append(quote(r.text)).append(",\"dueAt\":").append(r.dueAt).append("}");
            }
            return sb.append("]").toString();
        }

        @JavascriptInterface
        public boolean canScheduleExact() { return scheduler.canScheduleExact(); }

        @JavascriptInterface
        public void openExactAlarmSettings() {
            ui.post(() -> {
                Intent i = scheduler.exactAlarmSettingsIntent();
                if (i != null) startActivity(i);
            });
        }

        @JavascriptInterface
        public void openMiuiSettings() { ui.post(MainActivity.this::showMiuiScreen); }

        @JavascriptInterface
        public void reportFailure(String message) {
            ui.post(() -> showFailure(message == null ? "حصل خطأ في الشاشة." : message));
        }

        @JavascriptInterface
        public boolean isMiui() {
            String manufacturer = Build.MANUFACTURER == null ? "" : Build.MANUFACTURER.toLowerCase(Locale.ROOT);
            return manufacturer.contains("xiaomi") || manufacturer.contains("redmi")
                    || manufacturer.contains("poco");
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_NOTIF) askMic();
    }

    @Override
    protected void onDestroy() {
        if (recognizer != null) recognizer.destroy();
        if (tts != null) { tts.stop(); tts.shutdown(); }
        super.onDestroy();
    }
}
