/* The whole app: a face that hears, answers, and remembers.
 *
 * No transcript, no buttons, no language picker on the default screen. Settings
 * are behind a long press on the face. Voice in, voice out.
 */

import { Face } from "./face.js";
import { Voice } from "./voice.js";
import { Brain } from "./brain.js";
import { Memory } from "./memory.js";

const PRESET = new URLSearchParams(location.search).get("face") || "lights";
const face = new Face(document.getElementById("stage"), PRESET);
const brain = new Brain();
const memory = new Memory();
brain.memory = memory;

const sheet = document.getElementById("sheet");
const hint = document.getElementById("hint");
const voiceNote = document.getElementById("voice-note");
const remindersEl = document.getElementById("reminders");
const lastWords = document.getElementById("lastwords");
const listenBtn = document.getElementById("toggle-listen");
const sayInput = document.getElementById("say");

let state = "idle";
let listeningEnabled = true;
let firstGesture = false;

/* ---------------------------------------------------------------- the loop */

const voice = new Voice({
  onFinal: (text) => handleUser(text, "voice"),
  onPartial: () => {},
  onError: (msg) => {
    lastWords.textContent = msg;
    setState("idle");
  },
  onSpeakingChange: (speaking) => {
    if (speaking) {
      setState("speaking");
    } else if (state === "speaking") {
      face.setMouth(0);
      setState(listeningEnabled ? "listening" : "idle");
      resumeListening();
    }
  },
  onWord: (_i, level) => face.setMouth(level),
});

function setState(next) {
  state = next;
  face.setState(next === "speaking" ? "speaking" : next);
}

async function handleUser(text, source) {
  const clean = String(text || "").trim();
  if (!clean) return;
  face.touch();
  memory.remember(clean, { source });
  lastWords.textContent = clean;
  setState("thinking");
  const answer = await brain.reply(clean);
  face.setExpression(answer.expression || "neutral");
  setState("speaking");
  await voice.speak(answer.text);
  setState(listeningEnabled ? "listening" : "idle");
  resumeListening();
  renderReminders();
}

/* Hands-free: it is listening whenever it is open and not speaking. */
function resumeListening() {
  if (!listeningEnabled || state === "speaking" || document.hidden) return;
  if (!voice.canHear) return;
  if (!firstGesture) return;                 // browsers need one gesture first
  setState("listening");
  voice.startListening();
}

/* Barge-in: a touch or a tap while it talks stops it. On a phone with a real
 * echo-cancelling capture path the microphone does this on its own; in the
 * browser the gesture is the honest stand-in, and the sheet says so. */
function interrupt() {
  if (state === "speaking") {
    voice.stopSpeaking();
    face.setMouth(0);
    setState("listening");
    resumeListening();
    return true;
  }
  return false;
}

/* -------------------------------------------------------------- the touch */

const touch = { downAt: 0, x: 0, y: 0, moved: 0, active: false };

function react(kind) {
  face.touch();
  if (kind === "pat") {
    face.setState("pleased");
    face.setMouth(0.12);
    setTimeout(() => face.setMouth(0), 700);
  } else if (kind === "stroke") {
    face.setState("pleased");
    face.setMouth(0.28);
    if (navigator.vibrate) navigator.vibrate(20);
    setTimeout(() => face.setMouth(0), 500);
  } else {
    face.setState(Math.random() < 0.5 ? "surprised" : "annoyed");
    if (navigator.vibrate) navigator.vibrate([15, 40, 15]);
  }
  clearTimeout(react._t);
  react._t = setTimeout(() => setState(listeningEnabled ? "listening" : "idle"), 2200);
}

const stage = document.getElementById("stage");
stage.addEventListener("pointerdown", (e) => {
  firstGesture = true;
  touch.active = true;
  touch.downAt = performance.now();
  touch.x = e.clientX;
  touch.y = e.clientY;
  touch.moved = 0;
  face.touch();
  if (interrupt()) { touch.active = false; return; }
});
stage.addEventListener("pointermove", (e) => {
  if (!touch.active) return;
  touch.moved = Math.max(touch.moved, Math.hypot(e.clientX - touch.x, e.clientY - touch.y));
});
stage.addEventListener("pointerup", () => {
  if (!touch.active) return;
  touch.active = false;
  const ms = performance.now() - touch.downAt;
  if (ms > 700 && touch.moved < 20) { openSheet(); return; }
  const kind = ms < 160 && touch.moved < 12 ? "poke" : touch.moved > 40 ? "stroke" : ms > 380 ? "pat" : "poke";
  react(kind);
  resumeListening();
});

/* ------------------------------------------------------------- the sheet */

function openSheet() {
  renderReminders();
  voiceNote.textContent = voice.voiceNote;
  sheet.classList.add("show");
}
function closeSheet() {
  sheet.classList.remove("show");
  resumeListening();
}

document.getElementById("close-sheet").addEventListener("click", closeSheet);
document.getElementById("send").addEventListener("click", () => {
  const text = sayInput.value.trim();
  sayInput.value = "";
  if (text) handleUser(text, "typed");
});
sayInput.addEventListener("keydown", (e) => {
  if (e.key === "Enter") document.getElementById("send").click();
});

for (const btn of document.querySelectorAll("[data-lang]")) {
  btn.addEventListener("click", () => {
    voice.setLanguage(btn.dataset.lang);
    voiceNote.textContent = voice.voiceNote;
    for (const b of document.querySelectorAll("[data-lang]")) b.classList.toggle("active", b === btn);
    if (state === "listening") { voice.stopListening(); resumeListening(); }
  });
}

listenBtn.addEventListener("click", () => {
  listeningEnabled = !listeningEnabled;
  listenBtn.textContent = listeningEnabled ? "وقف السمع" : "شغّل السمع";
  if (listeningEnabled) resumeListening(); else voice.stopListening();
});

function renderReminders() {
  const pending = memory.pending();
  if (!pending.length) { remindersEl.textContent = "مفيش تذكيرات."; return; }
  remindersEl.innerHTML = pending
    .map((r) => `${r.text} — ${r.resolved || new Date(r.dueAt).toLocaleString("ar-EG")}`)
    .join("<br>");
}

/* --------------------------------------------------------------- reminders */

memory.onFire = (record) => {
  lastWords.textContent = `فاكرك: ${record.text}`;
  face.setExpression("happy");
  setState("speaking");
  voice.speak(`فاكرك: ${record.text}`).then(() => {
    setState(listeningEnabled ? "listening" : "idle");
    resumeListening();
  });
  if (navigator.vibrate) navigator.vibrate([200, 100, 200]);
};

const missed = memory.resume(new Date(), memory.onFire);
if (missed.length) {
  lastWords.textContent = `تذكيرات فاتت: ${missed.map((m) => m.text).join("، ")}`;
}

/* ------------------------------------------------------------------- boot */

voice.setLanguage("ar-EG");
voiceNote.textContent = voice.voiceNote;
setState("idle");

// The hint appears once, then fades; the screen is the face after that.
setTimeout(() => hint.classList.add("show"), 900);
setTimeout(() => hint.classList.remove("show"), 5200);

document.addEventListener("visibilitychange", () => {
  if (!document.hidden) resumeListening();
});

/* Demo states for screenshots and for a machine with no microphone. */
const demo = new URLSearchParams(location.search).get("demo");
if (demo) {
  setTimeout(() => {
    if (demo === "asleep" || demo === "annoyed" || demo === "pleased") face.snapTo(demo);
    else if (demo === "listening") setState("listening");
    else if (demo === "speaking") {
      setState("speaking");
      let t = 0;
      setInterval(() => { t += 1; face.setMouth(0.35 + 0.5 * Math.abs(Math.sin(t / 2.2))); }, 90);
    }
  }, 350);
}

function loop(now) {
  face.frame(now);
  requestAnimationFrame(loop);
}
requestAnimationFrame(loop);

window.companion = { face, voice, brain, memory, handleUser, get state() { return state; } };
