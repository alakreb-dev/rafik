/* What it remembers, and why it can be trusted.
 *
 * Every record carries its text, when it was said, and how it arrived. The
 * assistant answers from records only; if nothing is stored, it says it does not
 * know instead of filling the gap.
 *
 * Storage is localStorage: it survives closing the app and reloading the page,
 * and `export()` produces a file he can keep, so a reinstall does not erase his
 * assistant. Nothing leaves the phone.
 */

const KEY = "rafik.memory.v1";
const MAX_FACTS = 500;
const MAX_EVENTS = 200;

function emptyStore() {
  return { version: 1, createdAt: new Date().toISOString(), facts: [], reminders: [], events: [] };
}

function uid() {
  return Math.random().toString(36).slice(2, 10) + Date.now().toString(36);
}

export class Memory {
  constructor(storage = globalThis.localStorage) {
    this.storage = storage;
    this.data = this._load();
    this._timers = new Map();
    this.onFire = null;
  }

  _load() {
    try {
      const raw = this.storage?.getItem(KEY);
      if (!raw) return emptyStore();
      const parsed = JSON.parse(raw);
      if (!parsed || parsed.version !== 1) return emptyStore();
      parsed.facts ||= [];
      parsed.reminders ||= [];
      parsed.events ||= [];
      return parsed;
    } catch (_) {
      return emptyStore();
    }
  }

  save() {
    try {
      this.storage?.setItem(KEY, JSON.stringify(this.data));
    } catch (_) {
      // Storage full or blocked: the assistant keeps working for this session.
    }
  }

  /** A thing he told me. `source` is "voice" or "typed". */
  remember(text, { source = "voice", kind = "fact" } = {}) {
    const record = {
      id: uid(), text: String(text).trim(), at: new Date().toISOString(), source, kind,
    };
    this.data.facts.unshift(record);
    if (this.data.facts.length > MAX_FACTS) this.data.facts.length = MAX_FACTS;
    this.save();
    return record;
  }

  /** Everything known about a word, newest first. */
  recall(query, limit = 5) {
    const words = String(query || "").toLowerCase().split(/\s+/).filter((w) => w.length > 2);
    if (!words.length) return this.data.facts.slice(0, limit);
    return this.data.facts
      .filter((f) => words.some((w) => f.text.toLowerCase().includes(w)))
      .slice(0, limit);
  }

  /** A scheduled thing. `say` is what the app will read back to him. */
  addReminder({ text, dueAt, said, resolved }) {
    const record = {
      id: uid(),
      text: String(text).trim(),
      said: said || String(text).trim(),
      resolved,
      dueAt: new Date(dueAt).toISOString(),
      createdAt: new Date().toISOString(),
      status: "pending",
    };
    this.data.reminders.push(record);
    if (this.data.reminders.length > MAX_EVENTS) this.data.reminders.shift();
    this.save();
    this._arm(record);
    return record;
  }

  pending() {
    return this.data.reminders.filter((r) => r.status === "pending");
  }

  /** Called once at start: re-arm what is still ahead, report what was missed. */
  resume(now = new Date(), onFire = this.onFire) {
    const overdue = [];
    for (const r of this.data.reminders) {
      if (r.status !== "pending") continue;
      if (new Date(r.dueAt).getTime() <= now.getTime()) {
        r.status = "missed";
        overdue.push(r);
      } else {
        this._arm(r, onFire);
      }
    }
    if (overdue.length) this.save();
    return overdue;
  }

  _arm(record, onFire = this.onFire) {
    if (!onFire) return;
    const delay = new Date(record.dueAt).getTime() - Date.now();
    if (delay <= 0 || delay > 12 * 3600 * 1000) return;   // >12h: re-armed on next open
    clearTimeout(this._timers.get(record.id));
    const timer = setTimeout(() => {
      const live = this.data.reminders.find((r) => r.id === record.id);
      if (!live || live.status !== "pending") return;
      live.status = "done";
      this.save();
      onFire(live);
    }, delay);
    this._timers.set(record.id, timer);
  }

  cancel(id) {
    const r = this.data.reminders.find((x) => x.id === id);
    if (!r) return false;
    r.status = "canceled";
    clearTimeout(this._timers.get(id));
    this.save();
    return true;
  }

  /** A file he can keep. */
  export() {
    return JSON.stringify(this.data, null, 2);
  }

  import(json) {
    const parsed = JSON.parse(json);
    if (!parsed || parsed.version !== 1) throw new Error("not a Rafik memory file");
    this.data = { ...emptyStore(), ...parsed };
    this.save();
    return this.data.facts.length + this.data.reminders.length;
  }

  stats() {
    return {
      facts: this.data.facts.length,
      reminders: this.data.reminders.length,
      pending: this.pending().length,
      since: this.data.createdAt,
    };
  }
}
