/* Voice in and out, using only what the phone already has.
 *
 * Hearing: the browser's own recogniser (Chrome on Android, Arabic). Speaking:
 * the phone's speech engine, preferring an Egyptian Arabic voice when the device
 * has one installed. If either is missing, the app says so and the typed input
 * still works - the face and the conversation never depend on the microphone.
 */

const SR = window.SpeechRecognition || window.webkitSpeechRecognition;

export class Voice {
  constructor({ onFinal, onPartial, onError, onSpeakingChange, onWord }) {
    this.onFinal = onFinal || (() => {});
    this.onPartial = onPartial || (() => {});
    this.onError = onError || (() => {});
    this.onSpeakingChange = onSpeakingChange || (() => {});
    this.onWord = onWord || (() => {});

    this.recognition = null;
    this.listening = false;
    this.voice = null;
    this.lang = "ar-EG";
    this.voiceNote = "الصوت: مش متظبط";
    this._loadVoices();
    if (window.speechSynthesis) {
      speechSynthesis.addEventListener("voiceschanged", () => this._loadVoices());
    }
  }

  get canHear() {
    return Boolean(SR);
  }

  /** Switch the language it listens and answers in. */
  setLanguage(lang) {
    this.lang = lang;
    this._loadVoices();
    return this.voiceNote;
  }

  _loadVoices() {
    if (!window.speechSynthesis) return;
    const voices = speechSynthesis.getVoices() || [];
    const want = (this.lang || "ar-EG").toLowerCase();
    const base = want.split("-")[0];
    const exact = voices.filter((v) => (v.lang || "").toLowerCase().replace("_", "-") === want);
    const sameBase = voices.filter((v) => (v.lang || "").toLowerCase().startsWith(base));
    const egyptian = voices.filter((v) => /ar[-_]eg/i.test(v.lang || "") || /egypt|مصر/i.test(v.name));

    this.voice = exact[0] || (base === "ar" ? egyptian[0] : null) || sameBase[0] || null;
    const NAMES = { "ar-EG": "مصري", "ar-SA": "سعودي", "ar": "فصحى", en: "إنجليزي" };
    const label = NAMES[this.lang] || this.lang;
    if (this.voice) {
      const actual = (this.voice.lang || "").replace("_", "-");
      const mismatch = base === "ar" && !/^ar/i.test(actual) ? " (الصوت مش عربي!)" : "";
      const flavour = /ar[-_]eg/i.test(actual) ? "مصري" : actual;
      this.voiceNote = `الصوت: ${label} — بيستخدم ${flavour}${mismatch}`;
    } else {
      this.voiceNote = `الصوت: مفيش صوت ${label} على الجهاز`;
    }
  }

  startListening() {
    if (!SR) {
      this.onError("المتصفح ده مش بيدعم الاستماع. اكتب في الخانة.");
      return false;
    }
    if (this.listening) return true;
    const rec = new SR();
    rec.lang = this.lang;
    rec.interimResults = true;
    rec.continuous = false;
    rec.maxAlternatives = 1;

    rec.onstart = () => {
      this.listening = true;
    };
    rec.onresult = (ev) => {
      let interim = "";
      for (let i = ev.resultIndex; i < ev.results.length; i++) {
        const res = ev.results[i];
        if (res.isFinal) {
          const text = (res[0] && res[0].transcript || "").trim();
          if (text) this.onFinal(text);
        } else {
          interim += res[0] && res[0].transcript || "";
        }
      }
      if (interim) this.onPartial(interim.trim());
    };
    rec.onerror = (ev) => {
      const map = {
        "not-allowed": "المتصفح رافض المايك. لازم الصفحة تكون https وتسمح بالمايك.",
        "service-not-allowed": "خدمة الاستماع مش متاحة على الجهاز ده.",
        "no-speech": "مسمعتش حاجة. جرّب تاني.",
        network: "الاستماع محتاج نت ومقدرش يوصل.",
        aborted: "",
      };
      const msg = map[ev.error] ?? `خطأ في الاستماع: ${ev.error}`;
      if (msg) this.onError(msg);
    };
    rec.onend = () => {
      this.listening = false;
    };

    try {
      rec.start();
      this.recognition = rec;
      return true;
    } catch (err) {
      this.onError("مقدرتش أفتح المايك.");
      return false;
    }
  }

  stopListening() {
    if (this.recognition) {
      try { this.recognition.stop(); } catch (_) { /* already stopped */ }
    }
    this.listening = false;
  }

  /**
   * Speak `text`. Returns a promise that resolves when the sound ends.
   * Word boundaries drive the mouth; if the engine sends none, a fallback
   * timer keeps it moving so the face is never frozen while it talks.
   */
  speak(text) {
    return new Promise((resolve) => {
      if (!window.speechSynthesis) {
        this.onSpeakingChange(false);
        resolve();
        return;
      }
      speechSynthesis.cancel();
      const u = new SpeechSynthesisUtterance(text);
      u.lang = (this.voice && this.voice.lang) || this.lang;
      if (this.voice) u.voice = this.voice;
      u.rate = 1.0;
      u.pitch = 1.05;

      let boundarySeen = false;
      let fallback = null;
      let done = false;

      const finish = () => {
        if (done) return;
        done = true;
        clearInterval(fallback);
        this.onSpeakingChange(false);
        resolve();
      };

      u.onstart = () => {
        this.onSpeakingChange(true);
        fallback = setInterval(() => this.onWord(null, 0.5 + Math.random() * 0.5), 110);
      };
      u.onboundary = (ev) => {
        boundarySeen = true;
        this.onWord(ev.charIndex, 0.85);
      };
      u.onend = finish;
      u.onerror = finish;

      // Safety: some Android engines never fire onend.
      const guard = setTimeout(finish, Math.min(60000, 1400 + text.length * 130));
      const clear = () => clearTimeout(guard);
      u.addEventListener("end", clear);
      u.addEventListener("error", clear);

      setTimeout(() => {
        if (!boundarySeen) this.onWord(null, 0.4);
      }, 400);

      speechSynthesis.speak(u);
    });
  }

  stopSpeaking() {
    if (window.speechSynthesis) speechSynthesis.cancel();
  }
}
