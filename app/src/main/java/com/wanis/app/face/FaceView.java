package com.wanis.app.face;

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
 * The face, drawn natively on Canvas.
 *
 * Two large eyes and a small mouth, both flat and emissive on true black. Every
 * expression is a shape change - no decoration, no glossy spheres. The mouth is
 * always there: it is what carries the difference between content and confused,
 * and the reference has one.
 *
 * States are a fixed named set, and each one is tied to an event in the
 * conversation, never to a mood drift of its own:
 *
 *   LISTENING / IDLE   round, wide eyes, small closed mouth
 *   THINKING           narrowed, slanted eyes, eyes up, mouth a thin line
 *   CONTENT            eyes curved upward, mouth a small smile
 *   SLEEPY / ASLEEP    closed lines, slow, z z z
 *   HEART              heart-shaped eyes, small open mouth
 *   SAD                downturned eyes, downturned mouth
 *   GLASSES            a thin rim and bridge: "I am looking at you"
 *   SKEPTICAL          one eye narrowed, one wide, mouth flat and off-centre
 *   CONFUSED           asymmetric eyes, mouth a small "o": did not get that
 *   SPEAKING           neutral eyes, mouth opening on the syllable
 *
 * NOT RUN ON A DEVICE. No emulator was available where this was written.
 */
public class FaceView extends View {

    public enum State {
        ASLEEP, WAKING, IDLE, LISTENING, THINKING, SPEAKING,
        CONTENT, HEART, SAD, GLASSES, SKEPTICAL, CONFUSED
    }

    private static final int CYAN = 0xFF3FE3FF;
    /** Backstop only: the app puts her to sleep on silence. This catches a stuck turn. */
    private static final long SLEEP_AFTER_MS = 15000;
    /**
     * The glow, and the only number that controls it. He said the lighting was
     * too much, so the colour stays strong and the spread is cut: this is one
     * soft rim a couple of pixels past the eye, with no second pass and no halo.
     *
     * 0 is no glow at all, 1 is what he has now, 1.5 would be the old look. If it
     * is still too much, lower this single number; nothing else needs touching.
     */
    private static final float GLOW = 1.0f;
    /** About 13 breaths a minute: slow enough to read as resting, not as frozen. */
    private static final float BREATH_PERIOD_MS = 4600f;
    /**
     * How far the face rises and falls, in drawing units (about a pixel and a half
     * on his phone). Too small reads as a frozen image, too large reads as a
     * pulsing blob. This is the one number to change if it looks dead.
     */
    private static final float BREATH_AMPLITUDE = 3.4f;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF rect = new RectF();

    private State state = State.IDLE;

    // eased parameters
    private float eyeOpen = 1f, tEyeOpen = 1f;
    private float curve = 0f, tCurve = 0f;
    private float sad = 0f, tSad = 0f;          // eyes turn down at the outer edge
    private float heart = 0f, tHeart = 0f;      // eyes become hearts
    private float glasses = 0f, tGlasses = 0f;
    private float mouth = 0f, tMouthShape = 0f; // 0 closed, 1 open "o", 2 smile, -1 frown
    private float speakOpen = 0f, speakTarget = 0f;
    private float gazeX = 0f, tGazeX = 0f;
    private float gazeY = 0f, tGazeY = 0f;
    private float glow = 0.35f, tGlow = 0.35f;
    private float zzz = 0f, tZzz = 0f;
    private float tilt = 0f, tTilt = 0f;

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
        paint.setColor(CYAN);
        paint.setStyle(Paint.Style.FILL);
    }

    // ------------------------------------------------------------------ api

    public void setFaceState(State next) {
        if (next == state) return;
        state = next;
        // defaults, then the differences
        tCurve = 0f; tSad = 0f; tHeart = 0f; tGlasses = 0f; tTilt = 0f;
        tMouthShape = 0f; tZzz = 0f; tGazeX = 0f; tGazeY = 0f; tGlow = 0.35f;

        switch (next) {
            case ASLEEP:    tEyeOpen = 0f;    tCurve = 0.2f; tZzz = 1f; tGlow = 0.12f; break;
            case WAKING:    tEyeOpen = 0.45f; tGlow = 0.25f; tZzz = 0.4f; break;
            case LISTENING: tEyeOpen = 1.12f; tGlow = 0.55f; break;
            case THINKING:  tEyeOpen = 0.62f; tGlow = 0.5f; tTilt = -5f; tGazeY = -0.45f; tMouthShape = 0f; break;
            case SPEAKING:  tEyeOpen = 1f;    tGlow = 0.6f; break;
            case CONTENT:   tEyeOpen = 0.9f;  tCurve = 1f; tGlow = 0.62f; tMouthShape = 2f; break;
            case HEART:     tEyeOpen = 1f;    tHeart = 1f; tGlow = 0.7f; tMouthShape = 1f; break;
            case SAD:       tEyeOpen = 0.75f; tSad = 1f; tGlow = 0.28f; tMouthShape = -1f; break;
            case GLASSES:   tEyeOpen = 1.05f; tGlasses = 1f; tGlow = 0.45f; break;
            case SKEPTICAL: tEyeOpen = 0.55f; tTilt = 6f; tGazeX = 0.45f; tGlow = 0.3f; tMouthShape = -0.5f; break;
            case CONFUSED:  tEyeOpen = 1.0f;  tTilt = -7f; tGazeX = -0.35f; tGlow = 0.4f; tMouthShape = 1f; break;
            case IDLE:
            default:        tEyeOpen = 1f; break;
        }
        lastActivity = SystemClock.uptimeMillis();
        if (next == State.WAKING) wakeUntil = lastActivity + 900;
        invalidate();
    }

    public State getFaceState() { return state; }

    /** Anything he does wakes it and counts as activity. */
    public void touch() {
        lastActivity = SystemClock.uptimeMillis();
        if (state == State.ASLEEP) setFaceState(State.WAKING);
    }

    /** 0..1 mouth opening while speaking, from the speech engine. */
    public void setMouth(float level) {
        speakTarget = Math.max(0f, Math.min(1f, level));
        invalidate();
    }

    // ---------------------------------------------------------------- draw

    @Override
    protected void onDraw(Canvas canvas) {
        long now = SystemClock.uptimeMillis();
        float k = 0.12f;
        eyeOpen += (tEyeOpen - eyeOpen) * k;
        curve += (tCurve - curve) * k;
        sad += (tSad - sad) * k;
        heart += (tHeart - heart) * k;
        glasses += (tGlasses - glasses) * k;
        mouth += (tMouthShape - mouth) * k;
        gazeX += (tGazeX - gazeX) * k;
        gazeY += (tGazeY - gazeY) * k;
        glow += (tGlow - glow) * k;
        zzz += (tZzz - zzz) * k;
        tilt += (tTilt - tilt) * k;
        speakOpen += (speakTarget - speakOpen) * 0.35f;

        if (state == State.WAKING && now > wakeUntil) setFaceState(State.IDLE);
        if ((state == State.IDLE || state == State.CONTENT) && now - lastActivity > SLEEP_AFTER_MS) {
            setFaceState(State.ASLEEP);
        }

        canvas.drawColor(Color.BLACK);

        float w = getWidth(), h = getHeight();
        float cx = w / 2f;
        float cy = w > h ? h * 0.46f : h * 0.44f;
        float s = Math.min(h / 390f, w / 620f);

        // Breathing. A sleeping face that does not move reads as a screen that
        // has stopped, which is the one thing she must never look like.
        float breath = (float) Math.sin(2 * Math.PI * (now % (long) BREATH_PERIOD_MS) / BREATH_PERIOD_MS);
        float sleepDepth = state == State.ASLEEP ? 1f : (state == State.WAKING ? 0.35f : 0f);
        if (sleepDepth > 0f) {
            cy += breath * BREATH_AMPLITUDE * s * sleepDepth;
        }

        // his eyes are large relative to the screen: keep them large
        float gap = 132 * s;
        float baseW = 96 * s;
        float open = Math.max(0f, Math.min(1.35f, eyeOpen));
        float ew = baseW;
        float eh = Math.max(3 * s, baseW * 0.95f * open);
        float radius = 30 * s;
        if (state == State.HEART) { eh = Math.max(eh, baseW * 0.9f); }
        if (state == State.GLASSES) { ew *= 1.02f; }

        float lookX = gazeX * 14 * s;
        float lookY = gazeY * 10 * s;

        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * gap * 0.5f + lookX;
            float ey = cy + lookY;
            float ehSide = eh;
            if (state == State.SKEPTICAL) ehSide = side < 0 ? eh * 0.55f : eh;   // one eye narrowed
            if (state == State.CONFUSED) ehSide = side < 0 ? eh * 0.8f : eh * 1.1f;

            canvas.save();
            canvas.rotate(tilt + side * (state == State.SKEPTICAL ? 8f : 0f), ex, ey);

            if (heart > 0.5f) {
                drawHeart(canvas, ex, ey, ew * 0.62f);
            } else if (curve > 0.3f) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(9 * s, ehSide * 0.42f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                float hw = ew * 0.36f;
                path.reset();
                path.moveTo(ex - hw, ey + 6 * s);
                path.quadTo(ex, ey - 16 * s, ex + hw, ey + 6 * s);
                canvas.drawPath(path, paint);
            } else if (sad > 0.3f) {
                // downturned: the outer edge falls
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(Math.max(9 * s, ehSide * 0.42f));
                paint.setStrokeCap(Paint.Cap.ROUND);
                float hw = ew * 0.36f;
                path.reset();
                path.moveTo(ex - hw * side, ey - 8 * s);
                path.quadTo(ex, ey + 12 * s, ex + hw * side, ey - 8 * s);
                canvas.drawPath(path, paint);
            } else if (ehSide < 6 * s) {
                paint.setStyle(Paint.Style.STROKE);
                paint.setStrokeWidth(6 * s);
                paint.setStrokeCap(Paint.Cap.ROUND);
                path.reset();
                path.moveTo(ex - ew / 2, ey);
                path.quadTo(ex, ey + 5 * s, ex + ew / 2, ey);
                canvas.drawPath(path, paint);
            } else {
                // the bloom is drawn, not shadowed: no layer type, no blend mode.
                // One tight pass, because a second wider one is what he called
                // too much lighting.
                drawBloom(canvas, ex, ey, ew, ehSide, radius, 1f + 0.18f * GLOW, 10f * GLOW);
                paint.setStyle(Paint.Style.FILL);
                rect.set(ex - ew / 2, ey - ehSide / 2, ex + ew / 2, ey + ehSide / 2);
                canvas.drawRoundRect(rect, Math.min(radius, ehSide / 2), Math.min(radius, ehSide / 2), paint);
            }
            canvas.restore();

            // the single small square highlight, as in the reference
            if (ehSide >= 6 * s && curve < 0.35f && heart < 0.5f) {
                paint.setStyle(Paint.Style.FILL);
                paint.setColor(0xEBFFFFFF);
                float hs = 8 * s;
                canvas.drawRect(ex - ew * 0.24f, ey - ehSide * 0.24f,
                        ex - ew * 0.24f + hs, ey - ehSide * 0.24f + hs, paint);
                paint.setColor(CYAN);
            }
        }

        if (glasses > 0.05f) drawGlasses(canvas, cx, cy, gap, baseW, lookX, lookY, s, glasses);
        drawMouth(canvas, cx, cy, s, now);

        if (zzz > 0.05f) drawZzz(canvas, now, cx, cy, 130 * s, s);

        boolean animating = state == State.SPEAKING || state == State.LISTENING
                || state == State.THINKING || state == State.WAKING;
        if (animating) postInvalidateOnAnimation();
        else postInvalidateDelayed(40);
    }

    /** One soft pass around an eye. Alpha only, so it behaves the same on every layer. */
    private void drawBloom(Canvas canvas, float ex, float ey, float ew, float eh,
                           float radius, float spread, float alpha) {
        if (alpha <= 0.5f) return;                 // GLOW at zero means no bloom at all
        int previous = paint.getAlpha();
        paint.setStyle(Paint.Style.FILL);
        paint.setColor(CYAN);
        paint.setAlpha((int) (alpha * (0.4f + glow)));
        float bx = ew * spread / 2f;
        float by = Math.max(eh, 12) * spread / 2f;
        rect.set(ex - bx, ey - by, ex + bx, ey + by);
        canvas.drawRoundRect(rect, radius * spread, radius * spread, paint);
        paint.setAlpha(previous);
    }

    private void drawHeart(Canvas canvas, float cx, float cy, float r) {
        paint.setStyle(Paint.Style.FILL);
        path.reset();
        path.moveTo(cx, cy + r * 0.85f);
        path.cubicTo(cx - r * 1.6f, cy - r * 0.2f, cx - r * 0.7f, cy - r * 1.1f, cx, cy - r * 0.35f);
        path.cubicTo(cx + r * 0.7f, cy - r * 1.1f, cx + r * 1.6f, cy - r * 0.2f, cx, cy + r * 0.85f);
        path.close();
        canvas.drawPath(path, paint);
    }

    private void drawGlasses(Canvas canvas, float cx, float cy, float gap, float baseW,
                             float lookX, float lookY, float s, float alpha) {
        int previous = paint.getAlpha();
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(3.5f * s);
        paint.setAlpha((int) (255 * alpha));
        float r = baseW * 0.62f;
        for (int side = -1; side <= 1; side += 2) {
            float ex = cx + side * gap * 0.5f + lookX;
            float ey = cy + lookY;
            canvas.drawCircle(ex, ey, r, paint);
        }
        canvas.drawLine(cx - gap * 0.5f + r + lookX, cy + lookY,
                cx + gap * 0.5f - r + lookX, cy + lookY, paint);
        paint.setAlpha(previous);
    }

    /** The mouth is always present. It carries content, confusion, apology. */
    private void drawMouth(Canvas canvas, float cx, float cy, float s, long now) {
        float my = cy + 108 * s;
        paint.setStyle(Paint.Style.FILL);

        if (state == State.SPEAKING) {
            float mh = Math.max(3 * s, 30 * s * Math.max(speakOpen, 0.1f));
            rect.set(cx - 26 * s, my - mh / 2, cx + 26 * s, my + mh / 2);
            canvas.drawRoundRect(rect, mh / 2, mh / 2, paint);
            return;
        }

        if (mouth > 1.2f) {                        // content: a small smile
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(6 * s);
            paint.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            path.moveTo(cx - 20 * s, my - 2 * s);
            path.quadTo(cx, my + 12 * s, cx + 20 * s, my - 2 * s);
            canvas.drawPath(path, paint);
        } else if (mouth > 0.5f) {                 // open "o": listening closely, or unsure
            canvas.drawCircle(cx, my, 9 * s, paint);
        } else if (mouth < -0.2f) {                // apology: downturned
            paint.setStyle(Paint.Style.STROKE);
            paint.setStrokeWidth(6 * s);
            paint.setStrokeCap(Paint.Cap.ROUND);
            path.reset();
            path.moveTo(cx - 20 * s, my + 6 * s);
            path.quadTo(cx, my - 8 * s, cx + 20 * s, my + 6 * s);
            canvas.drawPath(path, paint);
        } else {                                   // closed: a small rounded line
            rect.set(cx - 16 * s, my - 3 * s, cx + 16 * s, my + 3 * s);
            canvas.drawRoundRect(rect, 3 * s, 3 * s, paint);
        }
    }

    private void drawZzz(Canvas canvas, long now, float cx, float cy, float r, float s) {
        paint.setStyle(Paint.Style.FILL);
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setTextSize(28 * s);
        for (int i = 0; i < 3; i++) {
            float t = ((now % 4200) / 1400f + i * 0.33f) % 1f;
            paint.setAlpha((int) (255 * Math.max(0f, (1 - t) * zzz)));
            canvas.drawText("z", cx + r * (0.72f + t * 0.22f), cy - r * (0.55f + t * 0.75f), paint);
        }
        paint.setAlpha(255);
        paint.setTextAlign(Paint.Align.LEFT);
    }
}
