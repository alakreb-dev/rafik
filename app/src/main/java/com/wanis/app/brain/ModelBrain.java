package com.wanis.app.brain;

import com.wanis.app.link.Nxb;
import com.wanis.app.memory.MemoryApi;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Her real brain: his own model behind his own endpoint.
 *
 * The shape is the one every provider speaks - POST /v1/chat/completions with a
 * messages array - because his endpoint speaks it, and because a seam that only
 * one server can fill is not a seam.
 *
 * Three rules decide the whole design:
 *  1. She is never silent. If the request is slow she says "استنيني شوية" and the
 *     real answer replaces it; if it fails she answers from the rules in the same
 *     voice. A dead face is the one outcome that is not allowed.
 *  2. The wait is bounded. The first attempt gets about 1.2 seconds, because that
 *     is the bar for a first word; the whole request gets 12 seconds, and after
 *     that it is abandoned rather than left to rot.
 *  3. Raw upstream text never reaches him. A 500 with a stack trace in the body
 *     becomes one Arabic sentence, and the trace goes to the log.
 *
 * The key is not in this class and never in the build: it is read from settings
 * that were typed on the phone.
 */
public final class ModelBrain implements BrainEngine {

    /** How long the first word may wait before she says something herself. */
    private static final long FIRST_WAIT_MS = 1200;
    /** How long the whole answer may take before it is abandoned. */
    private static final long TOTAL_CAP_MS = 12_000;
    /** How much of the conversation travels with each turn. */
    private static final int HISTORY_TURNS = 8;
    private static final int MEMORY_FACTS = 12;

    private static final String HOLDING = "استنيني شوية.";

    private final String endpoint;
    private final String key;
    private final String model;
    private final MemoryApi memory;
    private final RulesBrain fallback;
    private final ExecutorService io =
            Executors.newSingleThreadExecutor(runnable -> {
                Thread thread = new Thread(runnable, "nour-model");
                thread.setDaemon(true);
                return thread;
            });
    private final LinkedList<String[]> history = new LinkedList<>();
    private volatile Future<Reply> inFlight;
    private volatile String lastFailure = "";

    public ModelBrain(String endpoint, String key, String model,
                      MemoryApi memory, RulesBrain fallback) {
        this.endpoint = endpoint == null ? "" : endpoint.trim();
        this.key = key == null ? "" : key.trim();
        this.model = model == null || model.trim().isEmpty() ? ModelDefaults.MODEL : model.trim();
        this.memory = memory;
        this.fallback = fallback == null ? new RulesBrain(memory) : fallback;
    }

    public boolean configured() {
        return endpoint.startsWith("http") && !key.isEmpty();
    }

    public String lastFailure() {
        return lastFailure;
    }

    /**
     * What the rules would have said. Used when the model was slow and then
     * failed: two holding lines are worse than a real answer, even a plain one.
     */
    public Reply fallbackReply(String heard) {
        return fallback.reply(heard);
    }

    /** One turn. Blocks at most {@link #FIRST_WAIT_MS}; see the class comment. */
    @Override
    public Reply reply(String heard) {
        if (!configured()) return fallback.reply(heard);
        final String said = heard == null ? "" : heard.trim();
        if (said.isEmpty()) return fallback.reply(heard);

        inFlight = io.submit(() -> ask(said));
        try {
            Reply reply = inFlight.get(FIRST_WAIT_MS, TimeUnit.MILLISECONDS);
            if (reply != null) {
                remember(said, reply.text);
                return reply;
            }
            return fallback.reply(heard);
        } catch (TimeoutException slow) {
            // Still thinking: say something now, and speak the real answer when
            // it arrives. This is the only path that produces two utterances.
            return new Reply(HOLDING, "neutral", true);
        } catch (Throwable failed) {
            lastFailure = shortReason(failed);
            return fallback.reply(heard);
        }
    }

    /**
     * Waits for the answer that was still in flight when {@link #reply} returned a
     * holding line. Null when it failed or took longer than the cap.
     */
    public Reply awaitPending(long millis) {
        Future<Reply> pending = inFlight;
        if (pending == null) return null;
        try {
            long left = Math.max(1, Math.min(millis, TOTAL_CAP_MS));
            Reply reply = pending.get(left, TimeUnit.MILLISECONDS);
            if (reply != null) remember(null, reply.text);
            return reply;
        } catch (TimeoutException slow) {
            lastFailure = "timeout";
            pending.cancel(true);
            return null;
        } catch (Throwable failed) {
            lastFailure = shortReason(failed);
            return null;
        } finally {
            inFlight = null;
        }
    }

    /** For the tests and for a clean shutdown. */
    public void shutdown() {
        io.shutdownNow();
    }

    // ------------------------------------------------------------------ request

    private Reply ask(String heard) {
        HttpURLConnection connection = null;
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", messages(heard));
            body.put("temperature", 0.7);
            body.put("max_tokens", 220);
            body.put("stream", false);

            byte[] payload = Nxb.write(body).getBytes(StandardCharsets.UTF_8);
            connection = (HttpURLConnection) new URL(endpoint).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout((int) TOTAL_CAP_MS);
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            connection.setRequestProperty("Authorization", "Bearer " + key);
            connection.setRequestProperty("Accept", "application/json");

            OutputStream out = connection.getOutputStream();
            try {
                out.write(payload);
            } finally {
                out.close();
            }

            int status = connection.getResponseCode();
            if (status < 200 || status >= 300) {
                lastFailure = "http " + status;
                drain(connection.getErrorStream());
                return null;                       // the caller falls back to the rules
            }
            String text = read(connection.getInputStream());
            return parse(text);
        } catch (Throwable broken) {
            lastFailure = shortReason(broken);
            return null;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private List<Object> messages(String heard) {
        List<Object> messages = new ArrayList<>();
        messages.add(message("system", systemPrompt()));
        synchronized (history) {
            for (String[] turn : history) messages.add(message(turn[0], turn[1]));
        }
        messages.add(message("user", heard));
        return messages;
    }

    private static Map<String, Object> message(String role, String content) {
        Map<String, Object> message = new LinkedHashMap<>();
        message.put("role", role);
        message.put("content", content);
        return message;
    }

    /** Her persona, plus what she remembers, plus the one rule that outranks style. */
    private String systemPrompt() {
        StringBuilder prompt = new StringBuilder(Persona.SYSTEM_PROMPT);
        if (memory != null) {
            List<MemoryApi.Entry> facts = memory.recent(MEMORY_FACTS);
            if (!facts.isEmpty()) {
                prompt.append("\n# اللي فاكراه عنه\n");
                for (MemoryApi.Entry fact : facts) {
                    prompt.append("- ").append(fact.value).append('\n');
                }
            }
        }
        prompt.append("\n# قاعدة فوق كل حاجة\n");
        prompt.append("- لو مش متأكدة من حقيقة أو رقم أو موعد، قولي إنك مش متأكدة. ممنوع تخترعي.\n");
        prompt.append("- ردودك بصوت، فجملة أو اتنين، من غير رموز ولا تنسيق.\n");
        return prompt.toString();
    }

    @SuppressWarnings("unchecked")
    private Reply parse(String body) {
        Object parsed = Nxb.readJson(body);
        if (!(parsed instanceof Map)) return null;
        Object choices = ((Map<String, Object>) parsed).get("choices");
        if (!(choices instanceof List) || ((List<Object>) choices).isEmpty()) return null;
        Object first = ((List<Object>) choices).get(0);
        if (!(first instanceof Map)) return null;
        Object message = ((Map<String, Object>) first).get("message");
        if (!(message instanceof Map)) return null;
        Object content = ((Map<String, Object>) message).get("content");
        if (!(content instanceof String)) return null;
        String text = clean((String) content);
        if (text.isEmpty()) return null;
        return new Reply(text, expressionFor(text));
    }

    /**
     * A spoken reply, not a formatted one: no markdown, no lists, no emoji, no
     * quotes around the whole thing. The persona asks for this; a model sometimes
     * needs reminding.
     */
    static String clean(String raw) {
        String text = raw.replace("**", "").replace("__", "").replace("`", "")
                .replace("#", "").replace("*", "").replace("•", "")
                .replace("\r", " ").replace("\n", " ").trim();
        if (text.length() > 2 && text.startsWith("\"") && text.endsWith("\"")) {
            text = text.substring(1, text.length() - 1).trim();
        }
        while (text.contains("  ")) text = text.replace("  ", " ");
        return text;
    }

    private static String expressionFor(String text) {
        if (text.contains("😂") || text.contains("😄") || text.contains("!")) return "happy";
        if (text.contains("آسف") || text.contains("معلش")) return "sad";
        if (text.contains("؟")) return "neutral";
        return "neutral";
    }

    private void remember(String heard, String reply) {
        if (reply == null || reply.isEmpty()) return;
        synchronized (history) {
            if (heard != null) history.add(new String[]{"user", heard});
            history.add(new String[]{"assistant", reply});
            while (history.size() > HISTORY_TURNS * 2) history.removeFirst();
        }
    }

    private static String read(InputStream in) throws Exception {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buffer = new byte[4096];
        int read;
        while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
        return new String(out.toByteArray(), StandardCharsets.UTF_8);
    }

    private static void drain(InputStream in) {
        if (in == null) return;
        try {
            read(in);
        } catch (Exception ignored) {
            // the body of an error is not worth a second failure
        }
    }

    private static String shortReason(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isEmpty()) message = t.getClass().getSimpleName();
        return message.length() > 120 ? message.substring(0, 120) : message;
    }

    /** One Arabic sentence per failure, for the settings screen and the log. */
    public String failureSentence() {
        String reason = lastFailure == null ? "" : lastFailure.toLowerCase(java.util.Locale.ROOT);
        if (reason.startsWith("http 401") || reason.startsWith("http 403")) {
            // Which key, not just "the server": a user key fails on his
            // deployment and only the master key works.
            return "المفتاح اللي عندي مرفوض. محتاجة المفتاح الرئيسي مش مفتاح المستخدم.";
        }
        if (reason.startsWith("http 429")) return "السيرفر مشغول دلوقتي.";
        if (reason.startsWith("http 4")) return "السيرفر رفض الطلب.";
        if (reason.startsWith("http 5")) return "السيرفر وقع.";
        if (reason.contains("timeout")) return "السيرفر اتأخر.";
        if (reason.contains("unknownhost") || reason.contains("connect")) return "مفيش نت.";
        if (reason.isEmpty()) return "";
        return "حصلت مشكلة في السيرفر.";
    }
}
