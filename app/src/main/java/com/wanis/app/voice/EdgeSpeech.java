package com.wanis.app.voice;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;
import java.util.UUID;

/**
 * One request to the free neural voice service: configuration, then SSML, then
 * the audio frames back as MP3.
 *
 * No Android types here on purpose. This class is compiled and run on a desktop
 * JVM against the live service before it goes to the phone, so the protocol is
 * checked rather than assumed; the same class is what Android executes.
 */
final class EdgeSpeech {

    static final String HOST = "speech.platform.bing.com";
    static final String ORIGIN = "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold";
    private static final String CHROME_VERSION = "143.0.3650.75";
    private static final String PATH =
            "/consumer/speech/synthesize/readaloud/edge/v1?TrustedClientToken="
                    + EdgeGec.TRUSTED_TOKEN;
    static final int TIMEOUT_MS = 15000;

    /** The first attempt gets a short leash: a network that is present but broken must not
     *  cost him a minute of silence before the phone's own voice takes over. */
    static final int FIRST_TIMEOUT_MS = 4000;

    private EdgeSpeech() { }

    /** The connection could not be made at all: no route, no answer, a network leading nowhere. */
    static final class ConnectFailure extends IOException {
        ConnectFailure(IOException cause) { super(cause); }
    }

    /** Null when the service accepted the request but produced no audio. */
    static byte[] synth(String text, String voice) throws IOException {
        return synth(text, voice, TIMEOUT_MS);
    }

    static byte[] synth(String text, String voice, int timeoutMs) throws IOException {
        String query = PATH
                + "&ConnectionId=" + UUID.randomUUID().toString().replace("-", "")
                + "&Sec-MS-GEC=" + EdgeGec.token()
                + "&Sec-MS-GEC-Version=2-" + CHROME_VERSION;
        EdgeSocket ws;
        try {
            ws = EdgeSocket.open(HOST, query, ORIGIN, timeoutMs);
        } catch (IOException e) {
            // Nothing after this can succeed on the same network, so say so plainly and let
            // the caller fall back instead of trying the remaining voices.
            throw new ConnectFailure(e);
        }
        try {
            String stamp = timestamp();
            ws.sendText("X-Timestamp:" + stamp + "\r\n"
                    + "Content-Type:application/json; charset=utf-8\r\n"
                    + "Path:speech.config\r\n\r\n"
                    + "{\"context\":{\"synthesis\":{\"audio\":{\"metadataoptions\":"
                    + "{\"sentenceBoundaryEnabled\":\"false\",\"wordBoundaryEnabled\":\"false\"},"
                    + "\"outputFormat\":\"audio-24khz-48kbitrate-mono-mp3\"}}}}\r\n");

            String lang = voice.length() >= 5 ? voice.substring(0, 5) : "ar-EG";
            String ssml = "<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis'"
                    + " xml:lang='" + lang + "'><voice name='" + voice + "'>"
                    + "<prosody pitch='+0Hz' rate='-8%' volume='+0%'>"
                    + escape(text)
                    + "</prosody></voice></speak>";
            ws.sendText("X-RequestId:" + UUID.randomUUID().toString().replace("-", "") + "\r\n"
                    + "Content-Type:application/ssml+xml\r\n"
                    + "X-Timestamp:" + stamp + "Z\r\n"
                    + "Path:ssml\r\n\r\n" + ssml);

            ByteArrayOutputStream audio = new ByteArrayOutputStream();
            while (true) {
                EdgeSocket.Frame frame = ws.readMessage();
                if (frame == null) break;
                if (frame.opcode == EdgeSocket.OP_TEXT) {
                    if (frame.text().contains("Path:turn.end")) break;
                } else if (frame.opcode == EdgeSocket.OP_BINARY) {
                    if (frame.data.length < 2) continue;
                    int headerLength = ((frame.data[0] & 0xFF) << 8) | (frame.data[1] & 0xFF);
                    if (headerLength + 2 > frame.data.length) continue;
                    String header = new String(frame.data, 2, headerLength, StandardCharsets.UTF_8);
                    if (header.contains("Path:audio")) {
                        audio.write(frame.data, 2 + headerLength,
                                frame.data.length - 2 - headerLength);
                    }
                }
            }
            return audio.toByteArray();
        } finally {
            ws.close();
        }
    }

    private static String escape(String text) {
        return text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
    }

    private static String timestamp() {
        SimpleDateFormat f = new SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("GMT"));
        return f.format(new Date()) + " GMT+0000 (Coordinated Universal Time)";
    }
}
