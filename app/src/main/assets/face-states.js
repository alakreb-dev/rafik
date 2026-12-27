/* One definition of the face, shared by the page and the app.
 *
 * Each state is a set of targets the renderer eases towards - never a still
 * image, never a snap. The same numbers drive the canvas in the browser and the
 * native view in the APK, so the two cannot drift apart.
 */

export const STATES = {
  asleep: {
    eyeOpen: 0.0, curve: 0.2, brow: 2, mouthCurve: 0.05, mouthOpen: 0,
    tint: "#4d6f9b", glow: 0.12, gazeX: 0, gazeY: 0.35, headTilt: 4,
    breathe: 0.6, zzz: 1, ring: 0,
  },
  waking: {
    eyeOpen: 0.45, brow: -2, mouthCurve: 0.08, mouthOpen: 0.06,
    tint: "#7fa8cc", glow: 0.25, gazeX: 0, gazeY: 0.1, headTilt: 1,
    breathe: 1, zzz: 0.4, ring: 0,
  },
  idle: {
    eyeOpen: 1, curve: 0, brow: 0, mouthCurve: 0.12, mouthOpen: 0,
    tint: "#6fd3ff", glow: 0.35, gazeX: 0, gazeY: 0, headTilt: 0,
    breathe: 1, zzz: 0, ring: 0,
  },
  listening: {
    eyeOpen: 1.1, brow: -6, mouthCurve: 0.1, mouthOpen: 0,
    tint: "#6ef0b4", glow: 0.55, gazeX: 0, gazeY: -0.05, headTilt: -2,
    breathe: 1.05, zzz: 0, ring: 1,
  },
  thinking: {
    eyeOpen: 0.92, brow: -5, mouthCurve: 0.0, mouthOpen: 0,
    tint: "#ffc46b", glow: 0.5, gazeX: 0.35, gazeY: -0.45, headTilt: -3,
    breathe: 0.9, zzz: 0, ring: 0,
  },
  speaking: {
    eyeOpen: 1, brow: 0, mouthCurve: 0.25, mouthOpen: 0.5,
    tint: "#9ad8ff", glow: 0.6, gazeX: 0, gazeY: 0, headTilt: 0,
    breathe: 1.05, zzz: 0, ring: 0,
  },
  pleased: {
    eyeOpen: 0.9, curve: 1, brow: -8, mouthCurve: 0.85, mouthOpen: 0.12,
    tint: "#7ef0c2", glow: 0.62, gazeX: 0, gazeY: 0, headTilt: -1,
    breathe: 1.05, zzz: 0, ring: 0,
  },
  annoyed: {
    eyeOpen: 0.55, brow: 12, mouthCurve: -0.45, mouthOpen: 0,
    tint: "#8fa7d6", glow: 0.28, gazeX: 0.55, gazeY: 0.1, headTilt: 3,
    breathe: 1, zzz: 0, ring: 0,
  },
  bored: {
    eyeOpen: 0.42, brow: 4, mouthCurve: -0.15, mouthOpen: 0,
    tint: "#7e93ad", glow: 0.2, gazeX: 0.4, gazeY: 0.3, headTilt: 5,
    breathe: 0.75, zzz: 0, ring: 0,
  },
  surprised: {
    eyeOpen: 1.32, brow: -13, mouthCurve: 0.2, mouthOpen: 0.55,
    tint: "#ffb3c7", glow: 0.7, gazeX: 0, gazeY: 0, headTilt: -4,
    breathe: 1.1, zzz: 0, ring: 0,
  },
};

/** Milliseconds each state takes to settle into the next one. */
export const TRANSITION_MS = {
  asleep: 900,
  waking: 650,
  idle: 420,
  listening: 260,
  thinking: 300,
  speaking: 180,
  pleased: 380,
  annoyed: 300,
  bored: 700,
  surprised: 120,
};

/** Which face a conversation expression maps to. */
export const EXPRESSION_TO_STATE = {
  neutral: "idle",
  happy: "pleased",
  sad: "bored",
  angry: "annoyed",
  surprised: "surprised",
  thinking: "thinking",
};

export const SLEEP_AFTER_MS = 45000;
