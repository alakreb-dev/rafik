package com.wanis.app.brain;

import com.wanis.app.link.Nxb;

import java.util.Map;

/**
 * The server-sent-events stream a model sends when `stream: true`.
 *
 * One line at a time: `data: {...}` carries a delta, `data: [DONE]` ends the
 * stream, and a line that is neither is ignored. Kept apart from the network code
 * so the parsing is tested with strings rather than with a live server.
 */
public final class Sse {

    private Sse() {
    }

    /** The text delta in one line, or null. Never throws on a line it does not know. */
    public static String delta(String line) {
        if (line == null) return null;
        String trimmed = line.trim();
        if (!trimmed.startsWith("data:")) return null;
        String payload = trimmed.substring(5).trim();
        if (payload.isEmpty() || "[DONE]".equals(payload)) return null;
        try {
            Object parsed = Nxb.readJson(payload);
            if (!(parsed instanceof Map)) return null;
            Object choices = ((Map<String, Object>) parsed).get("choices");
            if (!(choices instanceof java.util.List) || ((java.util.List<Object>) choices).isEmpty()) {
                return null;
            }
            Object first = ((java.util.List<Object>) choices).get(0);
            if (!(first instanceof Map)) return null;
            Object delta = ((Map<String, Object>) first).get("delta");
            if (!(delta instanceof Map)) return null;
            Object content = ((Map<String, Object>) delta).get("content");
            return content instanceof String ? (String) content : null;
        } catch (RuntimeException broken) {
            return null;                 // a partial line is not a reason to stop talking
        }
    }

    /** True on the line that ends the stream. */
    public static boolean done(String line) {
        if (line == null) return false;
        String trimmed = line.trim();
        return trimmed.equals("data: [DONE]") || trimmed.equals("data:[DONE]");
    }
}
