package com.wanis.app.brain;

/**
 * The seam the whole brain hangs on.
 *
 * Today there is exactly one implementation - RulesBrain - and it is the
 * ceiling of what offline rules can do. A model-backed implementation drops in
 * here without touching the face, the voice, the memory or the scheduler: they
 * all speak to this interface and nothing else.
 *
 * Contract for any implementation:
 *  - answer in Egyptian, one or two short sentences, never formal Arabic;
 *  - never invent a fact it cannot ground - say it does not know;
 *  - never block longer than the caller's patience (the app shows THINKING while
 *    it waits, and there is no spinner);
 *  - return `expression` from: neutral, happy, heart, sad, confused, annoyed,
 *    surprised. The face maps those to shapes.
 */
public interface BrainEngine {

    final class Reply {
        public final String text;
        public final String expression;
        public final long reminderAt;     // 0 when it is not a reminder
        public final String reminderText;
        /**
         * Optional split of the reply into separately spoken pieces, so a pause
         * after the opening line is a real pause instead of a comma.
         */
        public final String[] parts;

        public Reply(String text, String expression) { this(text, expression, 0L, null, null); }

        public Reply(String text, String expression, long reminderAt, String reminderText) {
            this(text, expression, reminderAt, reminderText, null);
        }

        public Reply(String text, String expression, String[] parts) {
            this(text, expression, 0L, null, parts);
        }

        private Reply(String text, String expression, long reminderAt, String reminderText,
                      String[] parts) {
            this.text = text;
            this.expression = expression;
            this.reminderAt = reminderAt;
            this.reminderText = reminderText;
            this.parts = parts;
        }
    }

    Reply reply(String heard);
}
