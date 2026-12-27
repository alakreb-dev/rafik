/* The brain, as much of it as fits on a phone with no server.
 *
 * Egyptian Arabic, rule based. It answers a small set of things it actually
 * knows - the time, the date, a reminder, who it is, what it can and cannot do -
 * and says plainly when it does not understand instead of inventing an answer.
 *
 * `window.COMPANION_ENDPOINT` (optional) points at a server that takes
 * {text} and returns {text}. When it is set, a reply the local rules do not
 * know is sent there; when it is not, the local answer stands. Nothing in the
 * app waits for the network.
 */

import { parseWhen, humanDate } from "./timeparse.js";

const DIGITS = { "٠": "0", "١": "1", "٢": "2", "٣": "3", "٤": "4", "٥": "5", "٦": "6", "٧": "7", "٨": "8", "٩": "9" };

export function normalize(text) {
  return String(text || "")
    .replace(/[٠-٩]/g, (d) => DIGITS[d] || d)
    .replace(/[\u064B-\u0652\u0670\u0640]/g, "")   // diacritics and tatweel
    .replace(/[أإآٱ]/g, "ا")
    .replace(/ى/g, "ي")
    .replace(/ؤ/g, "و")
    .replace(/ئ/g, "ي")
    .replace(/ة/g, "ه")
    .replace(/[؟?]/g, "?")
    .replace(/\s+/g, " ")
    .trim()
    .toLowerCase();
}

const AR_DAYS = ["الأحد", "الاتنين", "التلات", "الأربع", "الخميس", "الجمعة", "السبت"];
const AR_MONTHS = ["يناير", "فبراير", "مارس", "أبريل", "مايو", "يونيو", "يوليو",
  "أغسطس", "سبتمبر", "أكتوبر", "نوفمبر", "ديسمبر"];

function clockText(date) {
  const h24 = date.getHours();
  const h = h24 % 12 === 0 ? 12 : h24 % 12;
  const m = date.getMinutes();
  const period = h24 < 12 ? "الصبح" : h24 < 17 ? "بعد الضهر" : h24 < 21 ? "بالليل" : "بالليل";
  const minutePart = m === 0 ? "" : m === 15 ? " وربع" : m === 30 ? " ونص" : m === 45 ? " إلا ربع" : ` و${m} دقيقة`;
  return `الساعة ${h}${minutePart} ${period}`;
}

function dateText(date) {
  return `النهاردة ${AR_DAYS[date.getDay()]} ${date.getDate()} ${AR_MONTHS[date.getMonth()]} ${date.getFullYear()}`;
}

const JOKES = [
  "مرة واحد بخيل دخل مطعم، قال للجرسون: الحساب لو سمحت. الجرسون قاله: إنت لسه ما طلبتش. قاله: عشان كده بسأل.",
  "واحد صاحي لمراته الصبح قالها: أنا حلمت إنك بتعملي فطار. قالتله: وأنا حلمت إنك بتصحى تدبس.",
  "صاحبي بيقولي إنت بتتكلم كتير. قلتله: أنا مش بتكلم كتير، أنا بشرح.",
];

export class Brain {
  constructor({ name = "الرفيق" } = {}) {
    this.name = name;
    this.endpoint = globalThis.COMPANION_ENDPOINT || null;
    this.memory = null;          // set by the app: a Memory instance
    this.pending = null;         // a question waiting for his answer
    this.reminders = [];
    this.memory = { userName: null, lastTopic: null };
    this.jokeIndex = Math.floor(Math.random() * JOKES.length);
  }

  /** Returns {text, expression} — always, even when it has no idea. */
  async reply(input) {
    const raw = String(input || "").trim();
    const t = normalize(raw);

    const local = this._local(t, raw);
    if (local) return local;

    if (this.endpoint) {
      const remote = await this._remote(raw);
      if (remote) return remote;
    }

    return {
      text: "مش متأكد إني فهمت قصدك. أنا لسه صغير: بعرف الوقت والتاريخ، أفكرك بحاجة، أقول نكتة، وأحكيلك أنا بعمل إيه. جرّب واحد من دول.",
      expression: "neutral",
    };
  }

  _local(t, raw) {
    if (!t) return { text: "معلش، مسمعتش حاجة. جرّب تاني.", expression: "neutral" };

    if (/(اسمي|انا اسمي)\s+(\S+)/.test(t)) {
      // Take the whole name: "اسمي عبد الرحمن" is two words.
      const tail = t.split(/(?:اسمي|انا اسمي)/).pop().trim();
      const name = tail.split(/[،,.؟?]|\s+(?:و|عندي|انا)\s+/)[0].trim();
      this.memory.userName = name;
      return { text: `تشرفنا يا ${name}. أنا ${this.name}، وهفضل أفتكرك.`, expression: "happy" };
    }
    if (/(اسمك ايه|اسمك ايه؟|انت مين|مين انت)/.test(t)) {
      return { text: `أنا ${this.name}. وش على الشاشة، بسمعك وأرد عليك بالمصري.`, expression: "happy" };
    }
    if (/(ازيك|ازاي حالك|عامل ايه|اخبارك|صباح الخير|مساء الخير|اهلا|هاي|السلام عليكم)/.test(t)) {
      const who = this.memory.userName ? ` يا ${this.memory.userName}` : "";
      return { text: `أهلاً${who}. أنا سامعك. تحب نتكلم في إيه؟`, expression: "happy" };
    }
    if (/(الساعه|الوقت|كام ساعه)/.test(t)) {
      return { text: clockText(new Date()), expression: "neutral" };
    }
    if (/(التاريخ|النهارده كام|تاريخ النهارده|انهي يوم)/.test(t)) {
      return { text: dateText(new Date()), expression: "neutral" };
    }
    if (/(فكرني|ذكرني|نبهني)/.test(t) || this.pending) {
      const reminder = this._reminder(t, raw);
      if (reminder) return reminder;
    }
    if (/(فاكر ايه|انت فاكر|فاكر عني|افتكر)/.test(t)) {
      return this._recall(t);
    }
    if (/(نكته|نكتة|ضحكني|حاجه تضحك)/.test(t)) {
      const joke = JOKES[this.jokeIndex++ % JOKES.length];
      return { text: joke, expression: "happy" };
    }
    if (/(بتعمل ايه|تعرف تعمل ايه|امكانياتك|بتقدر تعمل)/.test(t)) {
      return {
        text: "بسمعك بالمايك، برد عليك بصوت، ووشي بيتفاعل معاك. بعرف الوقت والتاريخ، وفاكر لما تقولي اسمك، وأقدر أفكرك بحاجة بعد شوية. اللي مش بعمله: مش بشغل التورش ولا الصوت ولا المنبه، عشان ده محتاج تطبيق أندرويد مش صفحة.",
        expression: "neutral",
      };
    }
    if (/(بتشوف|بتشوفني|شايفني)/.test(t)) {
      return { text: "لأ، أنا مش بشوف. بس بسمعك. لو عايزني أشوف، ده محتاج كاميرا وتطبيق حقيقي.", expression: "neutral" };
    }
    if (/(الجو|الطقس|هتمطر)/.test(t)) {
      return { text: "مش متوصل بالأرصاد، فمش هخترعلك كلام عن الجو. لو فتحتلي نت أقدر أجيبه.", expression: "neutral" };
    }
    if (/(شكرا|متشكر|تسلم)/.test(t)) {
      return { text: "العفو. أنا موجود.", expression: "happy" };
    }
    if (/(بحبك|حبيبي|انت شاطر|جامد)/.test(t)) {
      return { text: "ده كلام كبير عليّا. خليني أستاهله الأول.", expression: "happy" };
    }
    if (/(سلام|باي|تصبح علي خير|اشوفك بعدين)/.test(t)) {
      return { text: "سلام. هسيب الشاشة منورة لحد ما ترجع.", expression: "neutral" };
    }
    if (/(انتي مين|انتَ مين|مين عملك|مين عملك)/.test(t)) {
      return { text: "اتعملت عندك على الجهاز. مش شركة، ولا سيرفر بعيد.", expression: "neutral" };
    }
    if (/(اخرس|اسكت|بلاش كلام)/.test(t)) {
      return { text: "تمام، ساكت.", expression: "sad" };
    }
    if (/(قول حاجه|اتكلم|قولي حاجه)/.test(t)) {
      return { text: "فاكر لما قلت إن الوش أهم من الهاردوير؟ أنا دلوقتي الوش، وباقي الجسم لسه ورق.", expression: "neutral" };
    }
    if (/^(اه|ايوه|تمام|ماشي|اوك|طيب)$/.test(t)) {
      return { text: "طيب. قولي عايز نعمل إيه.", expression: "neutral" };
    }
    return null;
  }

  _reminder(t, raw) {
    if (!this.memory) {
      return { text: "الذاكرة مش متظبطة في النسخة دي.", expression: "sad" };
    }

    // If we asked a question last turn, treat this answer as the missing piece.
    if (this.pending) {
      const answered = this.pending.options?.find(
        (o) => t.includes(o.label) || t.includes(o.hint || ""),
      );
      if (answered) {
        const record = this.memory.addReminder({
          text: this.pending.text,
          dueAt: answered.at.getTime(),
          said: this.pending.text,
          resolved: answered.say,
        });
        this.pending = null;
        return {
          text: `تمام، هفكرك ${record.resolved}. ${humanDate(new Date(record.dueAt))}.`,
          expression: "happy",
        };
      }
      this.pending = null;
    }

    const when = parseWhen(t);
    if (when.ok) {
      const record = this.memory.addReminder({
        text: raw, dueAt: when.at.getTime(), said: raw, resolved: when.say,
      });
      return {
        text: `تمام. هفكرك ${record.resolved} — ${humanDate(new Date(record.dueAt))}. لو الوقت غلط قولي دلوقتي.`,
        expression: "happy",
      };
    }
    if (when.reason === "ambiguous") {
      this.pending = {
        text: raw,
        options: when.options.map((o, i) => ({
          at: o.at, say: o.say, label: `${i + 1}`, hint: o.say,
        })),
      };
      const options = when.options.map((o, i) => `${i + 1}) ${o.say}`).join("، ولا ");
      return { text: `${when.question} ${options}؟`, expression: "neutral" };
    }
    return {
      text: "مش فاهم الوقت. قولي مثلاً: «فكرني بعد ١٠ دقايق» أو «بكرة الصبح الساعة ٧».",
      expression: "neutral",
    };
  }

  _recall(t) {
    if (!this.memory) return { text: "الذاكرة مش متظبطة في النسخة دي.", expression: "sad" };
    const facts = this.memory.recall(t.replace(/(فاكر|انت|عني|ايه|عن|افتكر)/g, " ").trim(), 4);
    if (!facts.length) {
      return { text: "معنديش حاجة مسجلة عن ده. اللي بتقوله بيتسجل، وأقدر أرجعه لك.", expression: "neutral" };
    }
    const lines = facts.map((f) => {
      const d = new Date(f.at);
      return `${f.text} (${humanDate(d)})`;
    });
    return { text: `ده اللي عندي: ${lines.join("؛ ")}.`, expression: "neutral" };
  }

  async _remote(text) {
    try {
      const res = await fetch(this.endpoint, {
        method: "POST",
        headers: { "content-type": "application/json" },
        body: JSON.stringify({ text }),
        signal: AbortSignal.timeout(6000),
      });
      if (!res.ok) return null;
      const data = await res.json();
      if (data && typeof data.text === "string" && data.text.trim()) {
        return { text: data.text, expression: data.expression || "neutral" };
      }
    } catch (_) {
      return null;
    }
    return null;
  }
}
