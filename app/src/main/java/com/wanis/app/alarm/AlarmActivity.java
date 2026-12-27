package com.wanis.app.alarm;

import android.app.Activity;
import android.content.Intent;
import android.os.Build;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/**
 * The screen that rings.
 *
 * Full screen, over the lock screen, screen turned on - the three things that
 * make an alarm an alarm rather than a notification he might sleep through. The
 * stop button is the only control, and it is large enough to hit without looking.
 *
 * If the alarm stream is muted the screen says so, because a silent alarm with no
 * explanation looks like the app failed.
 */
public class AlarmActivity extends Activity {

    private final AlarmTone tone = new AlarmTone();

    @Override
    @SuppressWarnings("deprecation")   // the pre-27 flags are the only path before setShowWhenLocked
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O_MR1) {
            setShowWhenLocked(true);
            setTurnScreenOn(true);
        } else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SHOW_WHEN_LOCKED
                    | WindowManager.LayoutParams.FLAG_TURN_SCREEN_ON);
        }
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);

        LinearLayout column = new LinearLayout(this);
        column.setOrientation(LinearLayout.VERTICAL);
        column.setGravity(Gravity.CENTER);
        column.setBackgroundColor(0xFF000000);

        String now = new SimpleDateFormat("h:mm", Locale.forLanguageTag("ar-EG"))
                .format(new Date());
        TextView clock = new TextView(this);
        clock.setText(now);
        clock.setTextColor(0xFF3FE3FF);
        clock.setTextSize(72);
        clock.setGravity(Gravity.CENTER);

        TextView hint = new TextView(this);
        hint.setText(AlarmTone.streamMuted(this) ? "الصوت مكتوم. ارفع صوت المنبه." : "صحصح يا صاحبي");
        hint.setTextColor(0xFF9AD9E8);
        hint.setTextSize(18);
        hint.setGravity(Gravity.CENTER);
        hint.setPadding(0, 24, 0, 48);

        TextView stop = new TextView(this);
        stop.setText("وقف");
        stop.setTextColor(0xFF000000);
        stop.setTextSize(24);
        stop.setGravity(Gravity.CENTER);
        stop.setBackgroundColor(0xFF3FE3FF);
        stop.setPadding(96, 28, 96, 28);
        stop.setOnClickListener(v -> {
            tone.stop();
            finish();
        });

        column.addView(clock);
        column.addView(hint);
        column.addView(stop);

        FrameLayout root = new FrameLayout(this);
        root.addView(column, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setContentView(root);

        tone.start(this);
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent != null && AlarmReceiver.ACTION_DISMISS.equals(intent.getAction())) {
            tone.stop();
            finish();
        }
    }

    @Override
    protected void onPause() {
        // A ringing screen that is no longer in front must not keep ringing: the
        // notification stays, and tapping it brings the ring back.
        tone.stop();
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        tone.stop();
        super.onDestroy();
    }
}
