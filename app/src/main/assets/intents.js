/* Turning what he says into a device command.
 *
 * Egyptian Arabic in, one intent out. This is the piece that has to be right
 * before any hardware or Wi-Fi work matters: "شغل التكييف" has to become a
 * single command with a temperature and a mode, or nothing else in the app
 * means anything.
 *
 * The parser is deliberately narrow. It knows air conditioner, light and TV,
 * and it says "مش فاهم" rather than guessing when a sentence does not fit.
 */

const DIGIT_WORDS = {
  "ستاشر": 16, "سبعتاشر": 17, "تمانتاشر": 18, "تسعتاشر": 19,
  "عشرين": 20, "واحد وعشرين": 21, "اتنين وعشرين": 22, "تلاته وعشرين": 23,
  "اربعه وعشرين": 24, "خمسه وعشرين": 25, "سته وعشرين": 26, "سبعه وعشرين": 27,
  "تمانيه وعشرين": 28, "تسعه وعشرين": 29, "تلاتين": 30,
};

export function normalize(input) {
  let t = String(input || "")
    .replace(/[٠-٩]/g, (d) => String("٠١٢٣٤٥٦٧٨٩".indexOf(d)))
    .replace(/[\u064B-\u0652\u0670\u0640]/g, "")
    .replace(/[أإآٱ]/g, "ا")
    .replace(/ى/g, "ي")
    .replace(/ة/g, "ه")
    .replace(/[؟?]/g, "?")
    .replace(/\s+/g, " ")
    .trim()
    .toLowerCase();
  return t;
}

const DEVICES = [
  { id: "ac", words: ["التكييف", "تكييف", "المكيف", "مكيف", "الكونديشن", "كونديشن", "ac"] },
  { id: "light", words: ["النور", "نور", "اللمبه", "لمبه", "الضوء", "ضوء", "النجفه", "light"] },
  { id: "tv", words: ["التليفزيون", "تليفزيون", "التلفزيون", "تلفزيون", "الشاشه", "tv"] },
];

const norm = (list) => list.map(normalize);
const ON = norm(["شغل", "افتح", "ولع", "شغلي", "افتحي", "on", "تشغيل"]);
const OFF = norm(["اقفل", "اطفي", "طفى", "اقفلي", "off", "قفل"]);
const UP = norm(["زود", "علي", "ارفع"]);
const DOWN = norm(["قلل", "وطي", "نزل", "خفض"]);

const MODES = [
  { id: "cool", words: ["بارد", "تبريد", "ساقع", "كول"] },
  { id: "heat", words: ["سخن", "سخونه", "تدفيه", "حر"] },
  { id: "fan", words: ["مروحه", "هوا", "تهويه"] },
  { id: "dry", words: ["جفف", "تجفيف", "رطوبه"] },
  { id: "auto", words: ["اوتو", "تلقائي"] },
];

const NORM_DEVICES = DEVICES.map((d) => ({ id: d.id, words: d.words.map(normalize) }));
const NORM_MODES = MODES.map((m) => ({ id: m.id, words: m.words.map(normalize) }));

function findDevice(t) {
  for (const d of NORM_DEVICES) {
    for (const w of d.words) {
      if (new RegExp(`(^|\\s)${w}($|\\s|\\?|\\.|،)`).test(t) || t.includes(w)) return d.id;
    }
  }
  return null;
}

function findTemperature(t) {
  const digits = t.match(/(?:^|\s)(\d{2})(?:\s|$|°| درجه| درجه?)/);
  if (digits) {
    const v = parseInt(digits[1], 10);
    if (v >= 16 && v <= 30) return v;
  }
  // longest phrase first, so "اربعه وعشرين" wins over "عشرين"
  const words = Object.keys(DIGIT_WORDS).sort((a, b) => b.length - a.length);
  for (const word of words) {
    if (t.includes(word)) return DIGIT_WORDS[word];
  }
  return null;
}

function findMode(t) {
  for (const m of NORM_MODES) {
    if (m.words.some((w) => t.includes(w))) return m.id;
  }
  return null;
}

const MODE_AR = { cool: "بارد", heat: "سخن", fan: "مروحه", dry: "تجفيف", auto: "اوتو" };

/**
 * @returns {{device:string, action:string, params:object, reply:string, confidence:number}|null}
 *   null when the sentence is not a device command.
 */
export function parseCommand(input) {
  const t = normalize(input);
  if (!t) return null;

  const device = findDevice(t);
  const wantsStatus = /(شغال|مقفول|فاضي|كام درجه|الوضع|حالته)/.test(t);

  if (!device) {
    // A bare "اقفل كل حاجة" is a real command: everything off.
    if (/(اقفل|اطفي).*(كل حاجه|الكل)/.test(t)) {
      return {
        device: "all", action: "off", params: {}, confidence: 0.7,
        reply: "تمام، قفلت كل حاجة.",
      };
    }
    return null;
  }

  if (wantsStatus && device) {
    return {
      device, action: "status", params: {}, confidence: 0.6,
      reply: device === "ac" ? "هبص على التكييف وأقولك." : "هشوف وأقولك.",
    };
  }

  const wantsOn = ON.some((w) => t.includes(w));
  const wantsOff = OFF.some((w) => t.includes(w));
  const temp = findTemperature(t);
  const mode = findMode(t);

  if (device === "ac") {
    if (wantsOff) {
      return { device, action: "off", params: {}, confidence: 0.9, reply: "قفلت التكييف." };
    }
    if (wantsOn || temp !== null || mode) {
      const params = {};
      if (temp !== null) params.temp = temp;
      if (mode) params.mode = mode;
      const bits = [];
      if (params.mode) bits.push(MODE_AR[params.mode]);
      if (params.temp) bits.push(`${params.temp} درجة`);
      return {
        device, action: "on", params, confidence: wantsOn ? 0.92 : 0.75,
        reply: bits.length ? `تمام، التكييف ${bits.join(" و")}.` : "شغلت التكييف.",
      };
    }
    if (UP.some((w) => t.includes(w)) || DOWN.some((w) => t.includes(w))) {
      const delta = UP.some((w) => t.includes(w)) ? 1 : -1;
      return {
        device, action: "step", params: { delta }, confidence: 0.7,
        reply: delta > 0 ? "زودت درجة." : "وطيت درجة.",
      };
    }
    return { device, action: "status", params: {}, confidence: 0.5, reply: "هبص على التكييف وأقولك." };
  }

  if (wantsOn && !wantsOff) {
    return { device, action: "on", params: {}, confidence: 0.9, reply: device === "light" ? "نورت." : "شغلت الشاشة." };
  }
  if (wantsOff && !wantsOn) {
    return { device, action: "off", params: {}, confidence: 0.9, reply: device === "light" ? "قفلت النور." : "قفلت الشاشة." };
  }
  return { device, action: "status", params: {}, confidence: 0.45, reply: "هشوف وأقولك." };
}
