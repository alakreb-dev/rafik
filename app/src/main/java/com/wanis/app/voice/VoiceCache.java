package com.wanis.app.voice;

import android.content.Context;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;

/**
 * Finished speech, on disk.
 *
 * The same sentence said twice should cost nothing the second time: the opening
 * line, "العفو.", "تمام." and every reminder she repeats go through this cache, so
 * the second time there is no network in the path at all. That is the cheapest
 * second of latency available - not a faster request, no request.
 *
 * Bounded on purpose: 48 entries, oldest removed first, and it lives in cacheDir
 * so Android can reclaim it if the phone is short of space.
 */
final class VoiceCache {

    private static final int MAX_ENTRIES = 48;

    private final File dir;

    VoiceCache(Context context) {
        this.dir = new File(context.getCacheDir(), "voice-cache");
        if (!dir.exists()) dir.mkdirs();
    }

    private static String key(String text, String voice, String rate, String pitch) {
        try {
            MessageDigest sha = MessageDigest.getInstance("SHA-256");
            byte[] digest = sha.digest((voice + "|" + rate + "|" + pitch + "|" + text)
                    .getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 16; i++) sb.append(String.format("%02x", digest[i]));
            return sb.toString();
        } catch (Exception e) {
            return Integer.toHexString((voice + rate + pitch + text).hashCode());
        }
    }

    byte[] get(String text, String voice, String rate, String pitch) {
        File f = new File(dir, key(text, voice, rate, pitch) + ".mp3");
        if (!f.exists() || f.length() < 500) return null;
        try {
            byte[] out = new byte[(int) f.length()];
            java.io.FileInputStream in = new java.io.FileInputStream(f);
            int read = 0;
            while (read < out.length) {
                int r = in.read(out, read, out.length - read);
                if (r < 0) break;
                read += r;
            }
            in.close();
            f.setLastModified(System.currentTimeMillis());   // keep it warm
            return out;
        } catch (IOException e) {
            return null;
        }
    }

    void put(String text, String voice, String rate, String pitch, byte[] mp3) {
        if (mp3 == null || mp3.length < 500) return;
        try {
            File f = new File(dir, key(text, voice, rate, pitch) + ".mp3");
            FileOutputStream out = new FileOutputStream(f);
            out.write(mp3);
            out.close();
            trim();
        } catch (IOException ignored) { }
    }

    private void trim() {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_ENTRIES) return;
        java.util.Arrays.sort(files, (a, b) -> Long.compare(a.lastModified(), b.lastModified()));
        for (int i = 0; i < files.length - MAX_ENTRIES; i++) files[i].delete();
    }
}
