/* The face.
 *
 * A canvas character with no dependencies: eyes that follow your finger, blinks,
 * brows and a mouth that moves with the speech engine's word boundaries.
 * Purely visual - it knows nothing about speech or the brain, it only draws the
 * state it is given.
 */

import { STATES, TRANSITION_MS, SLEEP_AFTER_MS, EXPRESSION_TO_STATE } from "./face-states.js";
import { PRESETS } from "./face-presets.js";

const NUMERIC = Object.keys(STATES.idle).filter((k) => typeof STATES.idle[k] === "number");

function hex(c) {
  const n = parseInt(c.slice(1), 16);
  return [(n >> 16) & 255, (n >> 8) & 255, n & 255];
}

function rgb(r, g, b) {
  return "#" + [r, g, b].map((v) => v.toString(16).padStart(2, "0")).join("");
}

export class Face {
  constructor(canvas, preset = "lights") {
    this.canvas = canvas;
    this.preset = PRESETS[preset] || PRESETS.lights;
    this.ctx = canvas.getContext("2d");
    this.state = "idle";
    this.expression = "neutral";
    this.params = { ...STATES.idle };
    this.target = { ...STATES.idle };
    this.speed = 0.12;
    this.lastActivity = performance.now();
    this.wakeUntil = 0;
    this.mouthOpen = 0;
    this.mouthTarget = 0;
    this.gaze = { x: 0, y: 0 };
    this.gazeTarget = { x: 0, y: 0 };
    this.blinkAt = 0;
    this.blinking = 0;
    this.phase = 0;
    this.listenLevel = 0;
    this.thinkingT = 0;
    this._resize();
    addEventListener("resize", () => this._resize());
    addEventListener("pointermove", (e) => this._point(e.clientX, e.clientY));
    addEventListener("pointerdown", (e) => this._point(e.clientX, e.clientY));
  }

  _resize() {
    const dpr = Math.min(2.5, devicePixelRatio || 1);
    const r = this.canvas.getBoundingClientRect();
    this.canvas.width = Math.round(r.width * dpr);
    this.canvas.height = Math.round(r.height * dpr);
    this.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    this.w = r.width;
    this.h = r.height;
  }

  _point(x, y) {
    const r = this.canvas.getBoundingClientRect();
    this.gazeTarget.x = ((x - r.left) / r.width - 0.5) * 2;
    this.gazeTarget.y = ((y - r.top) / r.height - 0.5) * 2;
  }

  /** Move to a state from the shared definition; the renderer eases into it. */
  setState(state, now = performance.now()) {
    if (!STATES[state] || state === this.state) return;
    if (state === "asleep") { this.params = { ...STATES.asleep }; this.target = { ...STATES.asleep }; this.state = state; this.lastActivity = now; return; }
    const from = TRANSITION_MS[this.state] || 400;
    const to = TRANSITION_MS[state] || 400;
    this.speed = Math.min(0.35, 16 / ((from + to) / 2));
    this.state = state;
    this.target = { ...STATES[state] };
    this.lastActivity = now;
  }

  /** Jump straight to a state with no transition. Used by the demo captures. */
  snapTo(state, now = performance.now()) {
    if (!STATES[state]) return;
    this.state = state;
    this.params = { ...STATES[state] };
    this.target = { ...STATES[state] };
    this.lastActivity = now;
  }

  setExpression(name) {
    this.expression = name;
    const mapped = EXPRESSION_TO_STATE[name];
    if (mapped && mapped !== this.state) this.setState(mapped);
  }

  /** Anything he does wakes it up. */
  touch(now = performance.now()) {
    this.lastActivity = now;
    if (this.state === "asleep" || this.state === "bored") {
      this.setState("waking", now);
      this.wakeUntil = now + 900;
    }
  }

  /** 0..1 mouth opening, driven by the speaker. */
  setMouth(v) {
    this.mouthTarget = Math.max(0, Math.min(1, v));
  }

  /** 0..1 microphone loudness, for the listening ring. */
  setLevel(v) {
    this.listenLevel = Math.max(0, Math.min(1, v));
  }

  frame(now) {
    const dt = 16;
    this.phase += dt / 1000;

    for (const key of NUMERIC) {
      this.params[key] += (this.target[key] - this.params[key]) * this.speed;
    }
    // colours ease too, so the light never jumps
    if (this.params.tint !== this.target.tint) {
      const a = hex(this.params.tint), b = hex(this.target.tint);
      const k = this.speed;
      this.params.tint = rgb(
        Math.round(a[0] + (b[0] - a[0]) * k),
        Math.round(a[1] + (b[1] - a[1]) * k),
        Math.round(a[2] + (b[2] - a[2]) * k),
      );
    }

    if (this.state === "waking" && now > this.wakeUntil) this.setState("idle", now);
    if ((this.state === "idle" || this.state === "pleased" || this.state === "bored")
        && now - this.lastActivity > SLEEP_AFTER_MS) {
      this.setState("asleep", now);
    }
    this.mouthOpen += (this.mouthTarget - this.mouthOpen) * 0.35;
    this.gaze.x += (this.gazeTarget.x - this.gaze.x) * 0.12;
    this.gaze.y += (this.gazeTarget.y - this.gaze.y) * 0.12;

    if (this.blinking > 0) {
      this.blinking = Math.max(0, this.blinking - 0.12);
    } else if (now > this.blinkAt) {
      this.blinking = 1;
      this.blinkAt = now + 2600 + Math.random() * 3600;
    }

    this._draw(now);
  }

  /** Two lights on black. The whole face, for the default direction. */
  _drawLights(now) {
    const { ctx, w, h } = this;
    ctx.clearRect(0, 0, w, h);
    ctx.fillStyle = "#000000";
    ctx.fillRect(0, 0, w, h);

    const cx = w / 2;
    const cy = w > h ? h * 0.5 : h * 0.47;   // landscape: dead centre
    // Landscape: scale from the short edge (height), then cap so the lights stay
    // a comfortable size in the middle of a wide screen instead of filling it.
    const s = Math.min(h / 390, w / 620);
    const tint = this.preset.tint;
    const p = this.params;

    // one breath, barely visible: the eyes drift a pixel
    const drift = Math.sin(this.phase * 0.9) * 1.5 * s;
    const gap = 118 * s;
    const baseW = 84 * s;
    const open = Math.max(0, Math.min(1.35, p.eyeOpen));

    // shape of the light, per state
    let wScale = 1, hScale = open, radius = 26 * s, rotate = 0, curve = 0;
    if (this.state === "surprised") { wScale = 1.08; hScale = Math.min(1.35, open + 0.15); radius = 30 * s; }
    if (this.state === "annoyed") { wScale = 1.05; hScale = Math.min(0.42, open); rotate = 9; }
    if (this.state === "bored") { hScale = Math.min(0.5, open); rotate = 3; }
    curve = Math.max(0, Math.min(1, p.curve || 0));
    if (this.state === "thinking") { rotate = -4; }
    const lookX = p.gazeX * 12 * s;
    const lookY = p.gazeY * 10 * s;

    const glow = 6 + 10 * p.glow;
    for (const side of [-1, 1]) {
      const ex = cx + side * gap * 0.5 + lookX + drift * side * 0.3;
      const ey = cy + lookY;
      const ew = baseW * wScale;
      const eh = Math.max(3 * s, baseW * 0.92 * hScale);

      ctx.save();
      ctx.translate(ex, ey);
      ctx.rotate((side * rotate * Math.PI) / 180);
      ctx.shadowColor = tint;
      ctx.shadowBlur = glow * s;
      ctx.fillStyle = tint;

      if (curve > 0.02) {
        // pleased: the eye bends upward at the outer edge. The stroke and the
        // filled shape never both sit at full strength - that overlap is what
        // made the transition read as two eyes at once.
        const strokeA = Math.max(0, Math.min(1, (curve - 0.3) / 0.7));
        const fillA = Math.max(0, Math.min(1, 1 - curve * 1.4));
        if (strokeA > 0.01) {
          ctx.globalAlpha = strokeA;
          ctx.shadowBlur = glow * 0.6 * s;
          ctx.lineWidth = Math.max(7 * s, eh * 0.5);
          ctx.lineCap = "round";
          ctx.strokeStyle = tint;
          ctx.beginPath();
          const hw = ew * 0.38;   // keep the two arcs apart: they must not meet
          ctx.moveTo(-hw, 4 * s);
          ctx.quadraticCurveTo(0, -15 * s, hw, 4 * s);
          ctx.stroke();
        }
        if (fillA > 0.01) {
          ctx.globalAlpha = fillA;
          this._roundRect(-ew / 2, -eh / 2, ew, eh, Math.min(radius, eh / 2));
          ctx.fill();
        }
        ctx.globalAlpha = 1;
      } else if (eh < 6 * s) {
        // asleep: a thin line, closed
        ctx.lineWidth = 5 * s;
        ctx.lineCap = "round";
        ctx.strokeStyle = tint;
        ctx.beginPath();
        ctx.moveTo(-ew / 2, 0);
        ctx.quadraticCurveTo(0, 5 * s, ew / 2, 0);
        ctx.stroke();
      } else {
        // the eye itself: a rounded square of light, flat, soft-edged
        this._roundRect(-ew / 2, -eh / 2, ew, eh, Math.min(radius, eh / 2));
        ctx.fill();
      }
      ctx.restore();

      // one small bright square, upper-left of each eye, as in the reference
      if (eh >= 6 * s && curve < 0.35) {
        ctx.save();
        ctx.fillStyle = `rgba(255,255,255,${0.92 * (1 - curve / 0.35)})`;
        const hs = 7 * s;
        ctx.fillRect(ex - ew * 0.22 + lookX * 0.2, ey - eh * 0.22 + lookY * 0.2, hs, hs);
        ctx.restore();
      }
    }

    // a mouth exists only while it is speaking: a thin line that opens
    if (this.state === "speaking") {
      const mh = Math.max(2 * s, 26 * s * Math.max(this.mouthOpen, p.mouthOpen));
      ctx.save();
      ctx.shadowColor = tint;
      ctx.shadowBlur = 10 * s;
      ctx.fillStyle = tint;
      this._roundRect(cx - 26 * s, cy + 92 * s - mh / 2, 52 * s, mh, mh / 2);
      ctx.fill();
      ctx.restore();
    }

    if (p.zzz > 0.05) this._zzz(now, cx, cy, 120 * s, s);
  }

  _draw(now) {
    if (this.preset.style === "eyes") { this._drawLights(now); return; }
    const { ctx, w, h } = this;
    const cx = w / 2;
    const cy = h * 0.42;
    const s = Math.min(w / 440, h / 500);
    // The preset owns the colour family; the state modulates its strength, so a
    // mood change reads as warmth or coldness rather than a different character.
    const pal = { tint: this.preset.tint || this.params.tint, glow: this.params.glow };

    ctx.clearRect(0, 0, w, h);

    const bg = ctx.createRadialGradient(cx, cy, 20, cx, cy, Math.max(w, h) * 0.8);
    bg.addColorStop(0, this.preset.bg[0]);
    bg.addColorStop(1, this.preset.bg[1]);
    ctx.fillStyle = bg;
    ctx.fillRect(0, 0, w, h);

    // aura
    const aura = ctx.createRadialGradient(cx, cy, 40 * s, cx, cy, 260 * s);
    aura.addColorStop(0, this._alpha(pal.tint, 0.14 * pal.glow));
    aura.addColorStop(1, "rgba(0,0,0,0)");
    ctx.fillStyle = aura;
    ctx.beginPath();
    ctx.arc(cx, cy, 260 * s, 0, Math.PI * 2);
    ctx.fill();

    const breathe = 1 + Math.sin(this.phase * 1.1) * 0.008;
    const headR = 158 * s * breathe;

    // head plate
    ctx.save();
    ctx.shadowColor = this._alpha(pal.tint, 0.35);
    ctx.shadowBlur = 60 * s;
    if (this.preset.plate) {
      const headGrad = ctx.createLinearGradient(cx, cy - headR, cx, cy + headR);
      headGrad.addColorStop(0, this.preset.plate[0]);
      headGrad.addColorStop(0.55, this.preset.plate[1]);
      headGrad.addColorStop(1, this.preset.plate[2]);
      ctx.fillStyle = headGrad;
      this._roundRect(cx - headR * 1.06, cy - headR * 0.94, headR * 2.12, headR * 1.92, 88 * s);
      ctx.fill();
      ctx.restore();
      ctx.strokeStyle = this._alpha(pal.tint, this.preset.plateStroke);
      ctx.lineWidth = 1.4;
      this._roundRect(cx - headR * 1.06, cy - headR * 0.94, headR * 2.12, headR * 1.92, 88 * s);
      ctx.stroke();
    } else {
      ctx.restore();
    }

    // eyes
    const eyeDX = headR * this.preset.eyeSpacing;
    const eyeY = cy - headR * 0.06;
    const eyeW = headR * 0.235 * this.preset.eyeScale;
    const eyeH = headR * 0.275 * this.preset.eyeScale;
    const openness = this.params.eyeOpen;

    if (this.blinking > 0.4 || openness < 0.12) {
      ctx.strokeStyle = pal.tint;
      ctx.lineWidth = 4 * s;
      ctx.lineCap = "round";
      for (const side of [-1, 1]) {
        const ex = cx + side * eyeDX;
        ctx.beginPath();
        ctx.moveTo(ex - eyeW, eyeY);
        ctx.quadraticCurveTo(ex, eyeY + eyeH * 0.35, ex + eyeW, eyeY);
        ctx.stroke();
      }
    } else {
      for (const side of [-1, 1]) {
        const ex = cx + side * eyeDX;
        ctx.save();
        ctx.shadowColor = this._alpha(pal.tint, 0.7);
        ctx.shadowBlur = 26 * s;
        ctx.fillStyle = "#060d15";
        ctx.beginPath();
        ctx.ellipse(ex, eyeY, eyeW, eyeH * openness, 0, 0, Math.PI * 2);
        ctx.fill();
        ctx.restore();

        const px = ex + this.gaze.x * eyeW * 0.34;
        const py = eyeY + this.gaze.y * eyeH * 0.3;
        // iris: a soft disc with a bright centre, so the eye reads as looking
        const iris = ctx.createRadialGradient(px, py, eyeW * 0.12, px, py, eyeW * 0.78);
        iris.addColorStop(0, this._alpha(pal.tint, 1));
        iris.addColorStop(0.62, this._alpha(pal.tint, 0.85));
        iris.addColorStop(1, this._alpha(pal.tint, 0.18));
        ctx.fillStyle = iris;
        ctx.beginPath();
        ctx.arc(px, py, eyeW * 0.78 * Math.max(0.12, Math.min(1, openness)), 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "#061019";
        ctx.beginPath();
        ctx.arc(px, py, eyeW * 0.3 * Math.max(0.12, Math.min(1, openness)), 0, Math.PI * 2);
        ctx.fill();
        ctx.fillStyle = "rgba(255,255,255,.92)";
        ctx.beginPath();
        ctx.arc(px - eyeW * 0.24, py - eyeH * 0.24, eyeW * 0.16, 0, Math.PI * 2);
        ctx.fill();
      }
    }

    // brows: only if this direction has them, and never on a sleeping face
    const browAlpha = this.preset.brows ? Math.min(1, Math.max(0, (openness - 0.15) * 3)) : 0;
    const brow = this.params.brow;
    ctx.strokeStyle = this._alpha(pal.tint, 0.9 * browAlpha);
    ctx.lineWidth = 4 * s;
    ctx.lineCap = "round";
    if (browAlpha > 0.02) for (const side of [-1, 1]) {
      const bx = cx + side * eyeDX;
      const by = eyeY - eyeH - 17 * s + brow * s;
      ctx.beginPath();
      ctx.moveTo(bx - eyeW * 0.9, by + (side > 0 ? 4 : 0) * s);
      ctx.quadraticCurveTo(bx, by - 5 * s, bx + eyeW * 0.9, by + (side < 0 ? 4 : 0) * s);
      ctx.stroke();
    }

    // mouth
    const mouthY = cy + headR * 0.46;
    const mouthW = headR * 0.3;
    const open = Math.max(this.mouthOpen, this.params.mouthOpen * (this.state === "surprised" ? 1 : 0.35));
    ctx.save();
    ctx.shadowColor = this._alpha(pal.tint, 0.5);
    ctx.shadowBlur = 16 * s;
    ctx.fillStyle = "#050b12";
    ctx.strokeStyle = pal.tint;
    ctx.lineWidth = 2.6 * s;
    if (this.params.mouthCurve > 0.5 && open < 0.12) {
      ctx.beginPath();
      ctx.arc(cx, mouthY - 6 * s, mouthW, 0.15 * Math.PI, 0.85 * Math.PI);
      ctx.stroke();
    } else {
      ctx.beginPath();
      ctx.ellipse(cx, mouthY, mouthW, (5 + open * 26) * s, 0, 0, Math.PI * 2);
      ctx.fill();
      ctx.stroke();
    }
    ctx.restore();

    // listening ring
    if (this.params.ring > 0.05) {
      const level = 0.25 + this.listenLevel * 0.75;
      const pad = 14 * s + Math.sin(now / 240) * 3 * s;
      ctx.save();
      ctx.shadowColor = this._alpha("#6ef0b4", 0.5);
      ctx.shadowBlur = 24 * s;
      ctx.strokeStyle = this._alpha(this.params.tint, (0.22 + level * 0.45) * this.params.ring);
      ctx.lineWidth = 2;
      this._roundRect(cx - headR * 1.06 - pad, cy - headR * 0.94 - pad,
        headR * 2.12 + pad * 2, headR * 1.92 + pad * 2, 88 * s + pad);
      ctx.stroke();
      ctx.restore();

      // level bars, hanging from the chin like a voice meter
      const bars = 11;
      const yTop = cy + headR * 1.0 + 8 * s;
      for (let i = 0; i < bars; i++) {
        const t = now / 240 + i * 0.6;
        const bh = (6 + Math.abs(Math.sin(t)) * 22 * (0.35 + this.listenLevel)) * s;
        ctx.fillStyle = this._alpha(this.params.tint, (0.3 + this.listenLevel * 0.45) * this.params.ring);
        const bw = 4.6 * s;
        const bx = cx + (i - (bars - 1) / 2) * 13 * s;
        this._roundRect(bx - bw / 2, yTop, bw, bh, bw / 2);
        ctx.fill();
      }
    }

    this._zzz(now, cx, cy, headR, s);

    // thinking dots
    if (this.state === "thinking" && this.params.glow > 0.3) {
      for (let i = 0; i < 3; i++) {
        const t = now / 320 + i * 0.8;
        const r = (3.2 + Math.sin(t) * 1.6) * s;
        ctx.fillStyle = this._alpha("#ffc46b", 0.5 + Math.sin(t) * 0.3);
        ctx.beginPath();
        ctx.arc(cx + (i - 1) * 20 * s, cy + headR * 1.16, r, 0, Math.PI * 2);
        ctx.fill();
      }
    }
  }

  _zzz(now, cx, cy, headR, s) {
    const strength = this.params.zzz;
    if (strength < 0.05) return;
    const c = this.ctx;
    c.save();
    c.textAlign = "center";
    for (let i = 0; i < 3; i++) {
      const t = ((now / 1400) + i * 0.33) % 1;
      const size = (16 + i * 6) * s;
      const x = cx + headR * (0.72 + t * 0.22) + Math.sin(t * 6 + i) * 6 * s;
      const y = cy - headR * (0.55 + t * 0.75);
      c.globalAlpha = Math.max(0, (1 - t) * strength);
      c.fillStyle = this.params.tint;
      c.font = `600 ${size}px -apple-system, "Segoe UI", sans-serif`;
      c.fillText("z", x, y);
    }
    c.restore();
    c.globalAlpha = 1;
  }

  _alpha(hex, a) {
    const n = parseInt(hex.slice(1), 16);
    return `rgba(${(n >> 16) & 255}, ${(n >> 8) & 255}, ${n & 255}, ${a})`;
  }

  _unused() {}

  _roundRect(x, y, w, h, r) {
    const c = this.ctx;
    c.beginPath();
    c.moveTo(x + r, y);
    c.arcTo(x + w, y, x + w, y + h, r);
    c.arcTo(x + w, y + h, x, y + h, r);
    c.arcTo(x, y + h, x, y, r);
    c.arcTo(x, y, x + w, y, r);
    c.closePath();
  }
}
