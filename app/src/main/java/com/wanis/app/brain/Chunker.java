package com.wanis.app.brain;

/**
 * Turns a stream of model tokens into pieces she can start speaking.
 *
 * The rule is not "wait for a sentence". A model writing a long sentence would
 * leave her silent for two seconds; waiting for a full stop is what makes a
 * voice feel like a recording. So a chunk is released at the first clause
 * boundary, or after about four words, whichever comes first - short enough to
 * start immediately, long enough not to chop the prosody into confetti.
 *
 * Pure Java, so the boundaries are tested on a desk rather than on his phone.
 */
public final class Chunker {

    /** How many words are enough to speak, when no punctuation arrives. */
    private static final int WORDS_ENOUGH = 4;
    /** Below this, a chunk is not worth a round trip to the voice service. */
    private static final int MIN_CHARS = 6;
    /** No chunk grows past this, whatever the punctuation does. */
    private static final int MAX_CHARS = 90;

    private final StringBuilder pending = new StringBuilder();
    private int words;

    /** Feed one token (or a piece of one). Returns a chunk when one is ready, else null. */
    public String push(String token) {
        if (token == null || token.isEmpty()) return null;
        pending.append(token);
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == ' ' || c == '\n' || c == '\t') words++;
        }
        boolean clause = endsClause(token);
        boolean enough = words >= WORDS_ENOUGH && pending.length() >= MIN_CHARS;
        boolean tooLong = pending.length() >= MAX_CHARS;
        if ((clause && pending.length() >= MIN_CHARS) || enough || tooLong) {
            return take();
        }
        return null;
    }

    /** Whatever is left when the model stops. Null when there is nothing worth saying. */
    public String flush() {
        if (pending.toString().trim().length() < 1) {
            pending.setLength(0);
            words = 0;
            return null;
        }
        return take();
    }

    /** Abandon the current chunk: barge-in, or a turn that failed. */
    public void reset() {
        pending.setLength(0);
        words = 0;
    }

    public String pending() {
        return pending.toString();
    }

    private String take() {
        String chunk = pending.toString().trim();
        pending.setLength(0);
        words = 0;
        return chunk.isEmpty() ? null : chunk;
    }

    /**
     * True when the token carries a clause mark anywhere in it. Tokens arrive as
     * model pieces, not as words, so the mark is often in the middle of one:
     * "، روبوتك" ends on a letter but contains the comma that frees the chunk.
     */
    private static boolean endsClause(String token) {
        for (int i = 0; i < token.length(); i++) {
            char c = token.charAt(i);
            if (c == '،' || c == ',' || c == '.' || c == '!' || c == '؟' || c == '?'
                    || c == '؛' || c == ':' || c == '…') {
                return true;
            }
        }
        return false;
    }
}
