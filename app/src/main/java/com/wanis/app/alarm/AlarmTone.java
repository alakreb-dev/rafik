package com.wanis.app.alarm;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.media.RingtoneManager;
import android.net.Uri;

/**
 * The sound an alarm makes, on the alarm stream.
 *
 * The alarm stream is the one that is not silenced by the ring-volume being low,
 * and on MIUI it is the stream a person expects an alarm to use. If the phone has
 * no alarm tone at all it falls back to the notification tone, and if even that
 * is missing the screen still comes up - a silent alarm is worse than a quiet
 * one, but a missing screen would be worse than both.
 */
final class AlarmTone {

    private MediaPlayer player;

    void start(Context context) {
        Uri uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM);
        if (uri == null) uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_NOTIFICATION);
        if (uri == null) return;
        try {
            player = new MediaPlayer();
            player.setAudioAttributes(new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_ALARM)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                    .build());
            player.setDataSource(context, uri);
            player.setLooping(true);
            player.prepare();
            player.start();
        } catch (Exception e) {
            stop();
        }
    }

    void stop() {
        if (player == null) return;
        try {
            if (player.isPlaying()) player.stop();
        } catch (RuntimeException ignored) { }
        try {
            player.release();
        } catch (RuntimeException ignored) { }
        player = null;
    }

    /** Whether the alarm stream is muted, so the screen can say so honestly. */
    static boolean streamMuted(Context context) {
        AudioManager audio = (AudioManager) context.getSystemService(Context.AUDIO_SERVICE);
        return audio != null && audio.getStreamVolume(AudioManager.STREAM_ALARM) == 0;
    }
}
