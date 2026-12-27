package com.nexus.companion.face;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.View;

/**
 * The face, drawn natively. No WebView, no HTML, no assets.
 *
 * Two flat rounded-square eyes on true black, one small square highlight, and a
 * thin mouth that exists only while it speaks. Expressions come from the shape
 * and position of the two eyes, exactly as in the reference.
 *
 * This is a direct port of the web face's state machine: the same states, the
 * same easing, the same numbers. Nothing here is a mock-up - it draws on a real
 * Canvas and runs in the real view hierarchy.
 *
 * NOT RUN ON A DEVICE. There is no emulator on the machine this was written on.
 */
public class FaceView extends View {

    public enum State { ASLEEP, WAKING, IDLE, LISTENING, THINKING, SPEAKING, PLEASED, ANNOYED, BORED, SURPRISED }

    private static final int CYAN = 0xFF3FE3FF;
    private static final long SLEEP_AFTER_MS = 45000;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private State state = State.IDLE;
    private State target = State.IDLE;

    // eased parameters, ported from the web face
    private float eyeOpen = 1f;
    private float tEyeOpen = 1f;
    private float curve = 0f;
    private float tCurve = 0f;
    private float gazeX = 0f, tGazeX = 0f;
    private float gazeY = 0f, tGazeY = 0f;
    private float glowStrength = 0.35f, tGlow = 0.35f;
    private float zzz = 0f, tZzz = 0f;
    private float rotate = 0f, tRotate = 0f;

    private float mouth = 0f;          // 0..1, driven by the speech engine
    private float mouthTarget = 0f;
    private long lastActivity = SystemClock.uptimeMillis();
    private long wakeUntil = 0;

    public FaceView(Context context) {
        super(context);
        init();
    }

    public FaceView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init();
    }

    private void init() {
        setBackgroundColor(Color.BLACK);
        glow.setColor(CYAN);
        glow.setStyle(Paint.Style.FILL);
        paint.setColor(CYAN);
        paint.setStyle(Paint.Style.FILL);
    }

    // ------------------------------------------------------------------ api

    public void setFaceState(State next) {
        if (next == state) return;
        state = next;
        target = next;
        switch (next) {
            case ASLEEP:   tEyeOpen = 0f;   tCurve = 0.2f; tGlow = 0.12f; tZzz = 1f; tRotate = 0f; break;
            case WAKING:   tEyeOpen = 0.45f; tCurve = 0f;  tGlow = 0.25f; tZzz = 0.4f; tRotate = 0f; break;
            case LISTENING: tEyeOpen = 1.1f; tCurve = 0f;  tGlow = 0.55f; tZzz = 0f;  tRotate = 0f; break;
            case THINKING: tEyeOpen = 0.92f; tCurve = 0f;  tGlow = 0.5f;  tZzz = 0f;  tRotate = -4f; tGazeY = -0.4f; break;
            case SPEAKING: tEyeOpen = 1f;   tCurve = 0f;   tGlow = 0.6f;  tZzz = 0f;  tRotate = 0f; break;
            case PLEASED:  tEyeOpen = 0.9f; tCurve = 1f;   tGlow = 0.62f; tZzz = 0f;  tRotate = 0f; break;
            case ANNOYED:  tEyeOpen = 0.42f; tCurve = 0f;  tGlow = 0.28f; tZzz = 0f;  tRotate = 9f; tGazeX = 0.5f; break;
            case BORED:    tEyeOpen = 0.5f; tCurve = 0f;   tGlow = 0.2f;  tZzz = 0f;  tRotate = 3f; tGazeX = 0.4f; break;
            case SURPRISED: tEyeOpen = 1.32f; tCurve = 0f; tGlow = 0.7f;  tZzz = 0f;  tRotate = 0f; break;
            case IDLE:
            default:       tEyeOpen = 1f;   tCurve = 0f;   tGlow = 0.35f; tZzz = 0f;  tRotate = 0f;
                           tGazeX = 0f; tGazeY = 0f; break;
        }
        if (next != State.ANNOYED && next != State.BORED) { tGazeX = 0f; tGazeY = 0f; }
        lastActivity = SystemClock.uptimeMillis();
        if (next == State.WAKING) wakeUntil = lastActivity + 900;
        invalidate();
    }

    /** Anything he does wakes it. */
    public void touch() {
        lastActivity = SystemClock.uptimeMillis();
        if (state == State.ASLEEP || state == State.BORED) setFaceState(State.WAKING);
    }

    /** 0..1 mouth opening, from the speech engine's word boundaries. */
    public void setMouth(float level) {
        mouthTarget = Math.max(0f, Math.min(1f, level));
        invalidate();
    }

    public State getFaceState() {
        return state;
    }

    // ---------------------------------------------------------------- draw

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float k = 0.12f;   // easing per frame

        eyeOpen += (tEyeOpen - eyeOpen) * k;
        curve += (tCurve - curve) * k;
        gazeX += (tGazeX - gazeX) * k;
        gazeY += (tGazeY - gazeY) * k;
        glowStrength += (tGlow - glowStrength) * k;
        zzz += (tZzz - zzz) * k;
        rotate += (tRotate - rotate) * k;
        mouth += (mouthTarget - mouth) * 0.35f;

        if (state == State.WAKING && now > wakeUntil) setFaceState(State.IDLE);
        if ((state == State.IDLE || state == State.PLEASED || state == State.BORED)
                && now - lastActivity > SLEEP_AFTER_MS) {
            setFaceState(State.ASLEEP);
        }

        canvas.drawColor(Color.BLACK);

        float w = getWidth(), h = getHeight();
        float cx = w / 2f;
        float cy = w > h ? h * 0.5f : h * 0.47f;
        float s = Math.min(h / 390f, w / 620f);

        float gap = 118 * s;
        float baseW = 84 * s;
        float open = Math.max(0f, Math.min(1.35f, eyeOpen));
        float ew = baseW;
        float eh = Math.max(3 * s, baseW * 0.92f * open);
        float radius = 26 * s;
        if (state == State.SURPRISED) { ew *= 1.08f; eh = Math.min(baseW * 1.24f, eh + 12 * s); radius = 30 * s; }
        if (state == State.ANNOYED) { ew *= 1.05f; eh = Math.min(baseW * 0.39f, eh); }
        if (state == State.BORED) eh = Math.min(baseW * 0.46f, eh);

        float lookX = gazeX * 12 * s;
        float lookY = gazeY * 10 * s;

        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * gap * 0.5f + lookX;
            float ey = cy + lookY;

            canvas.save();
            canvas.rotate(side * rotate, ex, ey);
            glow.setShadowLayer(6 + 10 * glowStrength, 0, 0, CYAN);
            setLayerType(LAYER_TYPE_SOFTWARE, null);   // shadow on canvas needs it

            if (curve > 0.02f) {
                float strokeA = Math.max(0f, Math.min(1f, (curve - 0.3f) / 0.7f));
                float fillA = Math.max(0f, Math.min(1f, 1 - curve * 1.4f));
                if (strokeA > 0.01f) {
                    paint.setStyle(Paint.Style.STROKE);
                    paint.setStrokeWidth(Math.max(7 * s, eh * 0.5f));
                    paint.setStrokeCap(Paint.Cap.ROUND);
                    paint.setAlpha((int) (255 * strokeA));
                    float hw = ew * 0.38f;
                    path.reset();
                    path.moveTo(ex - hw, ey + 4 * s);
                    path.quadTo(ex, ey - 15 * s, ex + hw, ey + 4 * s);
                    canvas.drawPath(path, paint);
                }
                if (fillA > 0.01f) {
                    paint.setStyle(Paint.Style.FILL);
                    paint.setAlpha((int) (255 * fillA));
                    rect.set(ex - ew / 2, ey - eh / 2, ex + ew / 2, ey + eh / 2);
                    canvas.drawRoundRect(rect, Math.min(radius, eh / 2), Math.min(radius, eh / 2), paint);
                }
                paint.setAlpha(255);
            } else if (eh < 6 * s) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(5 * s);
                paint.setStrokeCap(Paint.Cap.ROUND);
                path.reset();
                path.moveTo(ex - ew / 2, ey);
                path.quadTo(ex, ey + 5 * s, ex + ew / 2, ey);
                canvas.drawPath(path, paint);
            } else {
                paint.setStyle(Paint.Style.FILL);
                rect.set(ex - ew / 2, ey - eh / 2, ex + ew / 2, ey + eh / 2);
                canvas.drawRoundRect(rect, Math.min(radius, eh / 2), Math.min(radius, eh / 2), paint);
            }
            canvas.restore();

            if (eh >= 6 * s && curve < 0.35f) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xEBFFFFFF);
                float hs = 7 * s;
                canvas.drawRect(ex - ew * 0.22f, ey - eh * 0.22f, ex - ew * 0.22f + hs, ey - eh * 0.22f + hs, paint);
                paint.setColor(CYAN);
            }
        }

        if (state == State.SPEAKING) {
            float mh = Math.max(2 * s, 26 * s * Math.max(mouth, 0.08f));
            paint.setStyle(Paint.Style.FILL);
            rect.set(cx - 26 * s, cy + 92 * s - mh / 2, cx + 26 * s, cy + 92 * s + mh / 2);
            canvas.drawRoundRect(rect, mh / 2, mh / 2, paint);
        }

        if (zzz > 0.05f) drawZzz(canvas, now, cx, cy, 120 * s, s);

        if (state == State.SPEAKING || state == State.LISTENING || state == State.THINKING) {
            postInvalidateOnAnimation();
        } else {
            postInvalidateDelayed(40);   // idle breathing, blinking, sleep timer
        }
    }

    private void drawZzz(Canvas canvas, long now, float cx, float cy, float r, float s) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(26 * s);
        for (int i = 0; i < 3; i++) {
            float t = ((now % 4200) / 1400f + i * 0.33f) % 1f;
            float alpha = Math.max(0f, (1 - t) * zzz);
            paint.setAlpha((int) (255 * alpha));
            canvas.drawText("z", cx + r * (0.72f + t * 0.22f), cy - r * (0.55f + t * 0.75f), paint);
        }
        paint.setAlpha(255);
    }
}
