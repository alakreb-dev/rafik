/* Understanding "بكرة الصبح الساعة ٧" — and admitting when it does not.
 *
 * The rule this file exists to enforce: never invent a time. If two readings are
 * possible, return them and let the app ask. A wrong reminder is worse than a
 * question, because after one invented appointment nothing else is believed.
 */

const AR_DIGITS = { "٠": 0, "١": 1, "٢": 2, "٣": 3, "٤": 4, "٥": 5, "٦": 6, "٧": 7, "٨": 8, "٩": 9 };

export const WEEKDAYS = {
  "السبت": 6, "الاحد": 0, "الاتنين": 1, "الثلاث": 2, "التلات": 2, "الاربع": 3,
  "الخميس": 4, "الجمعه": 5,
};

const WORD_NUMBERS = {
  "نص": 0.5, "ربع": 0.25, "تلات تربع": 0.75, "واحد": 1, "اتنين": 2, "تلاته": 3,
  "اربعه": 4, "خمسه": 5, "سته": 6, "سبعه": 7, "تمانيه": 8, "تسعه": 9, "عشره": 10,
  "حداشر": 11, "اتناشر": 12, "عشرين": 20, "تلاتين": 30, "اربعين": 40, "خمسين": 50,
  "ستين": 60,
};

export function normalize(input) {
  return String(input || "")
    .replace(/[٠-٩]/g, (d) => String(AR_DIGITS[d]))
    .replace(/[\u064B-\u0652\u0670\u0640]/g, "")
    .replace(/[أإآٱ]/g, "ا")
    .replace(/ى/g, "ي")
    .replace(/ة/g, "ه")
    .replace(/[؟?]/g, "?")
    .replace(/\s+/g, " ")
    .trim()
    .toLowerCase();
}

function numberFrom(t) {
  const digit = t.match(/\b(\d{1,2})\b/);
  if (digit) return parseInt(digit[1], 10);
  const words = Object.keys(WORD_NUMBERS).sort((a, b) => b.length - a.length);
  for (const w of words) if (t.includes(w)) return WORD_NUMBERS[w];
  return null;
}

const DAY_WORDS = ["يوم", "الأيام", "ايام"];

/** "بعد ٥ دقايق" / "بعد ساعة" / "بعد نص ساعة" */
const PERIOD_WORDS = ["ضهر", "عصر", "مغرب", "عشا", "ليل", "صبح", "فجر"];

function parseDelay(t) {
  // "بعد" only means a delay when a quantity follows it. "بعد الضهر" is a time
  // of day, not four hours from now - that bug made "الساعة ٤ بعد الضهر" into a
  // four-hour timer.
  const after = t.match(/بعد\s+([^\s]+)/);
  if (!after) return null;
  const token = after[1].replace(/^ال/, "");
  if (PERIOD_WORDS.includes(token)) return null;
  const n = numberFrom(token) ?? numberFrom(t);
  if (n === null) return null;
  let ms = null;
  if (/(ثانيه|ثواني|لحظه)/.test(t)) ms = n * 1000;
  else if (/(دقيقه|دقايق|دقيقتين)/.test(t)) ms = n * 60000;
  else if (/(ساعه|ساعات|ساعتين)/.test(t)) ms = n * 3600000;
  else if (DAY_WORDS.some((d) => t.includes(d))) ms = n * 86400000;
  return ms;
}

/** "الساعة ٧" / "٧ الصبح" / "٧ ونص بالليل" */
function parseClock(t) {
  const clockMatch = t.match(/(?:الساعه|الساعة)\s*(\d{1,2})(?:\s*(?:و\s*)?(نص|ربع|تلت|والربع|والنص))?/);
  const bareMatch = !clockMatch && t.match(/\b(\d{1,2})\s*(الصبح|بالليل|بعد الضهر|العصر|المغرب|بالعشا|ونص|و ربع)/);
  const m = clockMatch || bareMatch;
  if (!m) return null;

  let hour = parseInt(m[1], 10);
  const minutePart = m[2] || "";
  let minute = 0;
  if (/نص/.test(minutePart) || /ونص/.test(m[0])) minute = 30;
  if (/ربع/.test(minutePart) || /و ربع/.test(m[0])) minute = 15;
  if (/تلت/.test(minutePart)) minute = 20;

  let period = null;
  if (/(الصبح|صباح|الفجر)/.test(t)) period = "am";
  else if (/(بالليل|الليل|بالعشا|العشا|المغرب|العصر|بعد الضهر|الضهر)/.test(t)) period = "pm";

  if (hour > 23) return null;
  if (hour >= 13) { period = "24"; }
  return { hour, minute, period };
}

function nextWeekday(now, weekday) {
  const d = new Date(now);
  const delta = (weekday - d.getDay() + 7) % 7;
  d.setDate(d.getDate() + delta);
  return d;
}

function atTime(base, hour, minute) {
  const d = new Date(base);
  d.setHours(hour, minute, 0, 0);
  return d;
}

function humanTime(d) {
  const h24 = d.getHours();
  const h = h24 % 12 === 0 ? 12 : h24 % 12;
  const m = d.getMinutes();
  const period = h24 < 12 ? "الصبح" : h24 < 17 ? "بعد الضهر" : "بالليل";
  const mm = m === 0 ? "" : m === 15 ? " وربع" : m === 30 ? " ونص" : ` و${m}`;
  return `${h}${mm} ${period}`;
}

export function humanDate(d) {
  const days = ["الأحد", "الاتنين", "التلات", "الأربع", "الخميس", "الجمعة", "السبت"];
  const months = ["يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو",
    "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"];
  return `${days[d.getDay()]} ${d.getDate()} ${months[d.getMonth()]}`;
}

/**
 * @returns {{ok:true, at:Date, say:string} |
 *           {ok:false, reason:"none"|"ambiguous", options?:Array<{at:Date,say:string}>, question?:string}}
 */
export function parseWhen(input, now = new Date()) {
  const t = normalize(input);
  if (!t) return { ok: false, reason: "none" };

  const delay = parseDelay(t);
  if (delay !== null && delay > 0) {
    const at = new Date(now.getTime() + delay);
    const mins = Math.round(delay / 60000);
    const hours = Math.round(mins / 60);
    const say = delay < 60000
      ? `بعد ${Math.round(delay / 1000)} ثانية`
      : mins === 1 ? "بعد دقيقة"
      : mins === 2 ? "بعد دقيقتين"
      : mins < 60 ? `بعد ${mins} دقيقة`
      : hours === 1 ? "بعد ساعة"
      : hours === 2 ? "بعد ساعتين"
      : `بعد ${hours} ساعة`;
    return { ok: true, at, say: `${say} (${humanTime(at)})` };
  }

  const clock = parseClock(t);
  const wantsTomorrow = /(بكرة|بكره|غدا|غداً)/.test(t);
  const wantsToday = /(النهارده|دلوقتي|حالا)/.test(t);
  const weekday = Object.keys(WEEKDAYS).find((w) => t.includes(w));

  // Ambiguous "بكرة" between midnight and 4 am.
  if (wantsTomorrow && (now.getHours() < 4) && !clock) {
    const todayAt = atTime(now, 9, 0);
    const tomorrowAt = atTime(new Date(now.getTime() + 86400000), 9, 0);
    return {
      ok: false, reason: "ambiguous",
      options: [
        { at: todayAt, say: `النهاردة ${humanTime(todayAt)}` },
        { at: tomorrowAt, say: `بكرة ${humanTime(tomorrowAt)}` },
      ],
      question: "انت قصدك النهاردة ولا بكرة؟ الساعة عندك لسه ليل.",
    };
  }

  let base = new Date(now);
  if (wantsTomorrow) base.setDate(base.getDate() + 1);
  if (weekday) {
    const target = nextWeekday(now, WEEKDAYS[weekday]);
    if (target.toDateString() === now.toDateString() && !wantsToday) {
      const alsoNext = new Date(target.getTime() + 7 * 86400000);
      const withClock = clock ? atTime(target, clock.hour, clock.minute) : atTime(target, 9, 0);
      const withClockNext = clock ? atTime(alsoNext, clock.hour, clock.minute) : atTime(alsoNext, 9, 0);
      return {
        ok: false, reason: "ambiguous",
        options: [
          { at: withClock, say: `النهاردة ${humanTime(withClock)}` },
          { at: withClockNext, say: `الأسبوع الجاي ${humanTime(withClockNext)}` },
        ],
        question: `ال${weekday} النهاردة ولا الأسبوع الجاي؟`,
      };
    }
    base = target;
  }

  if (!clock) {
    if (wantsTomorrow || weekday) {
      const at = atTime(base, 9, 0);
      return { ok: true, at, say: `${wantsTomorrow ? "بكرة" : weekday} ${humanTime(at)}` };
    }
    return { ok: false, reason: "none" };
  }

  if (!clock.period) {
    const am = atTime(base, clock.hour, clock.minute);
    const pm = atTime(base, (clock.hour % 12) + 12, clock.minute);
    return {
      ok: false, reason: "ambiguous",
      options: [
        { at: am, say: `${humanTime(am)}` },
        { at: pm, say: `${humanTime(pm)}` },
      ],
      question: `${clock.hour} الصبح ولا ${clock.hour} بالليل؟`,
    };
  }

  let hour = clock.hour;
  if (clock.period === "am") hour = hour % 12;
  if (clock.period === "pm") hour = (hour % 12) + 12;

  let at = atTime(base, hour, clock.minute);
  if (!wantsTomorrow && !weekday && at.getTime() <= now.getTime()) {
    // "الساعة ٧" said at 8 pm means tomorrow, but say so rather than assume.
    const tomorrow = new Date(at.getTime() + 86400000);
    return {
      ok: false, reason: "ambiguous",
      options: [
        { at: tomorrow, say: `بكرة ${humanTime(tomorrow)}` },
      ],
      question: `الوقت ده عدّى النهاردة. أظبطه بكرة ${humanTime(tomorrow)}؟`,
    };
  }

  const prefix = wantsTomorrow ? "بكرة " : weekday ? `ال${weekday} ` : "";
  return { ok: true, at, say: `${prefix}${humanTime(at)}` };
}
