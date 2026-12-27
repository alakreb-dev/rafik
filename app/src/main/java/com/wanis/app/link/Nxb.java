package com.wanis.app.link;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * NXB/1 on the phone side: the same wire the firmware and the simulator speak.
 *
 * A frame is a little-endian u32 length that counts the type byte plus the
 * payload, then the type byte, then the payload. Control messages are UTF-8 JSON
 * in a type-1 frame. This file and {@code brain/nxb/protocol.py} are the two
 * implementations of one document, and {@code tools/nxb-check} drives this one
 * against the other over a pipe, so neither can drift silently.
 *
 * Deliberately small and dependency-free: no JSON library, no serial library,
 * nothing that has to be resolved at build time.
 */
public final class Nxb {

    public static final int VERSION = 1;
    public static final int MAX_FRAME = 65536;
    public static final int MAX_CONTROL = 4096;

    public static final int T_CONTROL = 0x01;
    public static final int T_AUDIO_DOWN = 0x02;
    public static final int T_AUDIO_UP = 0x03;
    public static final int T_DEBUG = 0x04;

    private Nxb() {
    }

    public static final class ProtocolError extends RuntimeException {
        public ProtocolError(String message) {
            super(message);
        }
    }

    public static final class Frame {
        public final int type;
        public final byte[] payload;

        public Frame(int type, byte[] payload) {
            this.type = type;
            this.payload = payload;
        }
    }

    // ------------------------------------------------------------------ framing

    public static byte[] frame(int type, byte[] payload) {
        if (type < T_CONTROL || type > T_DEBUG) {
            throw new ProtocolError("unknown frame type " + type);
        }
        byte[] body = payload == null ? new byte[0] : payload;
        int length = body.length + 1;
        if (length > MAX_FRAME) {
            throw new ProtocolError("frame too large: " + length);
        }
        byte[] out = new byte[4 + length];
        out[0] = (byte) (length & 0xFF);
        out[1] = (byte) ((length >>> 8) & 0xFF);
        out[2] = (byte) ((length >>> 16) & 0xFF);
        out[3] = (byte) ((length >>> 24) & 0xFF);
        out[4] = (byte) type;
        System.arraycopy(body, 0, out, 5, body.length);
        return out;
    }

    /** Incremental decoder: feed bytes as they arrive, get whole frames back. */
    public static final class Reader {
        private byte[] buffer = new byte[0];

        public List<Frame> feed(byte[] chunk) {
            if (chunk != null && chunk.length > 0) {
                byte[] joined = new byte[buffer.length + chunk.length];
                System.arraycopy(buffer, 0, joined, 0, buffer.length);
                System.arraycopy(chunk, 0, joined, buffer.length, chunk.length);
                buffer = joined;
            }
            List<Frame> frames = new ArrayList<>();
            int offset = 0;
            while (buffer.length - offset >= 4) {
                int length = (buffer[offset] & 0xFF)
                        | ((buffer[offset + 1] & 0xFF) << 8)
                        | ((buffer[offset + 2] & 0xFF) << 16)
                        | ((buffer[offset + 3] & 0xFF) << 24);
                if (length < 1 || length > MAX_FRAME) {
                    // Unrecoverable: there is no way to know where the next frame starts.
                    throw new ProtocolError("bad frame length " + length);
                }
                if (buffer.length - offset < 4 + length) break;
                int type = buffer[offset + 4] & 0xFF;
                if (type < T_CONTROL || type > T_DEBUG) {
                    throw new ProtocolError("unknown frame type " + type);
                }
                byte[] payload = new byte[length - 1];
                System.arraycopy(buffer, offset + 5, payload, 0, payload.length);
                frames.add(new Frame(type, payload));
                offset += 4 + length;
            }
            if (offset > 0) {
                byte[] rest = new byte[buffer.length - offset];
                System.arraycopy(buffer, offset, rest, 0, rest.length);
                buffer = rest;
            }
            return frames;
        }

        public int buffered() {
            return buffer.length;
        }
    }

    // ------------------------------------------------------------------ control

    public static byte[] control(Map<String, Object> message) {
        if (message == null || !(message.get("t") instanceof String)) {
            throw new ProtocolError("control message needs a string field 't'");
        }
        byte[] payload = write(message).getBytes(StandardCharsets.UTF_8);
        if (payload.length > MAX_CONTROL) {
            throw new ProtocolError("control message too large: " + payload.length);
        }
        return frame(T_CONTROL, payload);
    }

    @SuppressWarnings("unchecked")
    public static Map<String, Object> parse(byte[] payload) {
        if (payload.length > MAX_CONTROL) throw new ProtocolError("control message too large");
        Object value = readJson(new String(payload, StandardCharsets.UTF_8));
        if (!(value instanceof Map)) throw new ProtocolError("control message is not an object");
        Map<String, Object> message = (Map<String, Object>) value;
        if (!(message.get("t") instanceof String)) {
            throw new ProtocolError("control message has no string 't'");
        }
        return message;
    }

    /** Message builder, so the field order matches the reference implementation. */
    public static Map<String, Object> message(String type) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("t", type);
        return message;
    }

    public static Map<String, Object> with(Map<String, Object> message, String key, Object value) {
        message.put(key, value);
        return message;
    }

    // ---------------------------------------------------------------- tiny JSON

    public static String write(Object value) {
        StringBuilder out = new StringBuilder();
        writeValue(out, value);
        return out.toString();
    }

    @SuppressWarnings("unchecked")
    private static void writeValue(StringBuilder out, Object value) {
        if (value == null) {
            out.append("null");
        } else if (value instanceof String) {
            writeString(out, (String) value);
        } else if (value instanceof Boolean) {
            out.append(value.toString());
        } else if (value instanceof Double || value instanceof Float) {
            double d = ((Number) value).doubleValue();
            if (d == Math.rint(d) && Math.abs(d) < 1e15) out.append((long) d).append(".0");
            else out.append(d);
        } else if (value instanceof Number) {
            out.append(value.toString());
        } else if (value instanceof Map) {
            out.append('{');
            boolean first = true;
            for (Map.Entry<String, Object> entry : ((Map<String, Object>) value).entrySet()) {
                if (!first) out.append(',');
                first = false;
                writeString(out, entry.getKey());
                out.append(':');
                writeValue(out, entry.getValue());
            }
            out.append('}');
        } else if (value instanceof Iterable) {
            out.append('[');
            boolean first = true;
            for (Object item : (Iterable<Object>) value) {
                if (!first) out.append(',');
                first = false;
                writeValue(out, item);
            }
            out.append(']');
        } else {
            writeString(out, value.toString());
        }
    }

    private static void writeString(StringBuilder out, String text) {
        out.append('"');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            switch (c) {
                case '"': out.append("\\\""); break;
                case '\\': out.append("\\\\"); break;
                case '\n': out.append("\\n"); break;
                case '\r': out.append("\\r"); break;
                case '\t': out.append("\\t"); break;
                case '\b': out.append("\\b"); break;
                case '\f': out.append("\\f"); break;
                default:
                    if (c < 0x20) out.append(String.format("\\u%04x", (int) c));
                    else out.append(c);      // Arabic goes out as UTF-8, not as escapes
            }
        }
        out.append('"');
    }

    public static Object readJson(String text) {
        Json parser = new Json(text);
        parser.skip();
        Object value = parser.value();
        parser.skip();
        if (!parser.done()) throw new ProtocolError("trailing characters after JSON");
        return value;
    }

    private static final class Json {
        private final String s;
        private int i;

        Json(String s) {
            this.s = s;
        }

        boolean done() {
            return i >= s.length();
        }

        void skip() {
            while (i < s.length() && Character.isWhitespace(s.charAt(i))) i++;
        }

        Object value() {
            skip();
            if (done()) throw new ProtocolError("unexpected end of JSON");
            char c = s.charAt(i);
            switch (c) {
                case '{': return object();
                case '[': return array();
                case '"': return string();
                case 't': expect("true"); return Boolean.TRUE;
                case 'f': expect("false"); return Boolean.FALSE;
                case 'n': expect("null"); return null;
                default: return number();
            }
        }

        private Map<String, Object> object() {
            Map<String, Object> map = new LinkedHashMap<>();
            i++;                       // {
            skip();
            if (!done() && s.charAt(i) == '}') { i++; return map; }
            while (true) {
                skip();
                String key = string();
                skip();
                if (done() || s.charAt(i) != ':') throw new ProtocolError("expected ':'");
                i++;
                map.put(key, value());
                skip();
                if (done()) throw new ProtocolError("unterminated object");
                char c = s.charAt(i++);
                if (c == '}') return map;
                if (c != ',') throw new ProtocolError("expected ',' or '}'");
            }
        }

        private List<Object> array() {
            List<Object> list = new ArrayList<>();
            i++;                       // [
            skip();
            if (!done() && s.charAt(i) == ']') { i++; return list; }
            while (true) {
                list.add(value());
                skip();
                if (done()) throw new ProtocolError("unterminated array");
                char c = s.charAt(i++);
                if (c == ']') return list;
                if (c != ',') throw new ProtocolError("expected ',' or ']'");
            }
        }

        private String string() {
            if (done() || s.charAt(i) != '"') throw new ProtocolError("expected a string");
            i++;
            StringBuilder out = new StringBuilder();
            while (true) {
                if (done()) throw new ProtocolError("unterminated string");
                char c = s.charAt(i++);
                if (c == '"') return out.toString();
                if (c != '\\') { out.append(c); continue; }
                if (done()) throw new ProtocolError("unterminated escape");
                char e = s.charAt(i++);
                switch (e) {
                    case '"': out.append('"'); break;
                    case '\\': out.append('\\'); break;
                    case '/': out.append('/'); break;
                    case 'b': out.append('\b'); break;
                    case 'f': out.append('\f'); break;
                    case 'n': out.append('\n'); break;
                    case 'r': out.append('\r'); break;
                    case 't': out.append('\t'); break;
                    case 'u':
                        if (i + 4 > s.length()) throw new ProtocolError("bad \\u escape");
                        out.append((char) Integer.parseInt(s.substring(i, i + 4), 16));
                        i += 4;
                        break;
                    default: throw new ProtocolError("bad escape \\" + e);
                }
            }
        }

        private Object number() {
            int start = i;
            while (i < s.length() && "+-0123456789.eE".indexOf(s.charAt(i)) >= 0) i++;
            String text = s.substring(start, i);
            if (text.isEmpty()) throw new ProtocolError("expected a value");
            try {
                if (text.indexOf('.') < 0 && text.indexOf('e') < 0 && text.indexOf('E') < 0) {
                    return Long.parseLong(text);
                }
                return Double.parseDouble(text);
            } catch (NumberFormatException bad) {
                throw new ProtocolError("bad number " + text);
            }
        }

        private void expect(String word) {
            if (!s.startsWith(word, i)) throw new ProtocolError("expected " + word);
            i += word.length();
        }
    }

    /** Bytes to hex, for the golden vectors and for logs that must not lie. */
    public static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder(bytes.length * 2);
        for (byte b : bytes) out.append(String.format("%02x", b & 0xFF));
        return out.toString();
    }

    public static byte[] unhex(String text) {
        String clean = text.replaceAll("\\s", "");
        ByteArrayOutputStream out = new ByteArrayOutputStream(clean.length() / 2);
        for (int i = 0; i + 1 < clean.length(); i += 2) {
            out.write(Integer.parseInt(clean.substring(i, i + 2), 16));
        }
        return out.toByteArray();
    }
}
