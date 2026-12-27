package com.wanis.app.brain;

import com.wanis.app.link.Nxb;
import com.wanis.app.memory.MemoryApi;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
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

    /**
     * How long she waits in silence before answering from the rules. She never
     * announces the wait: a companion that narrates its own slowness is worse
     * than one that is simply slow.
     */
    private static final long SILENT_WAIT_MS = 6000;
    /** How long the whole answer may take before it is abandoned. */
    private static final long TOTAL_CAP_MS = 12_000;
    /** How much of the conversation travels with each turn. */
    private static final int HISTORY_TURNS = 8;
    private static final int MEMORY_FACTS = 12;

    /** One place her answers can come from. Order is priority. */
    public static final class Provider {
        public final String name;      // for the log only, never spoken
        public final String url;
        public final String key;       // empty for a keyless endpoint
        public final String model;
        public final int maxTokens;

        public Provider(String name, String url, String key, String model, int maxTokens) {
            this.name = name == null ? "?" : name;
            this.url = url == null ? "" : url.trim();
            this.key = key == null ? "" : key.trim();
            this.model = model == null || model.trim().isEmpty() ? ModelDefaults.MODEL : model.trim();
            this.maxTokens = maxTokens <= 0 ? 150 : maxTokens;
        }

        public boolean usable() {
            return url.startsWith("http");
        }
    }

    private final java.util.List<Provider> providers = new java.util.ArrayList<>();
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
    /** The free tier's allowance; null when no keyless provider is configured. */
    private final KeylessQuota quota;
    private volatile String lastFailure = "";
    /**
     * Why this turn went where it went: "rules:ACTION", "model:free",
     * "rules:timeout", "rules:quota". Read by the app for the log line, so the
     * class itself stays free of Android and testable on a desk.
     */
    private volatile String lastRoute = "";

    public ModelBrain(String endpoint, String key, String model,
                      MemoryApi memory, RulesBrain fallback) {
        this(java.util.Collections.singletonList(
                new Provider("deployment", endpoint, key, model, 220)), memory, fallback);
    }

    /**
     * The chain, in order: his deployment with a key, his own engine, a keyless
     * endpoint, and the rules underneath all of it. Only usable entries run, and
     * the first one that answers wins.
     */
    public ModelBrain(java.util.List<Provider> chain, MemoryApi memory, RulesBrain fallback) {
        this(chain, memory, fallback, null);
    }

    public ModelBrain(java.util.List<Provider> chain, MemoryApi memory, RulesBrain fallback,
                      KeylessQuota quota) {
        this.quota = quota;
        if (chain != null) {
            for (Provider provider : chain) {
                if (provider != null && provider.usable()) providers.add(provider);
            }
        }
        this.memory = memory;
        this.fallback = fallback == null ? new RulesBrain(memory) : fallback;
    }

    public boolean configured() {
        return !providers.isEmpty();
    }

    /** For the log: which providers exist, in order. Never spoken to him. */
    public String describeChain() {
        if (providers.isEmpty()) return "rules only";
        StringBuilder out = new StringBuilder();
        for (Provider provider : providers) {
            if (out.length() > 0) out.append(" > ");
            out.append(provider.name);
        }
        return out.toString();
    }

    public String lastFailure() {
        return lastFailure;
    }

    public String lastRoute() {
        return lastRoute;
    }

    /** Tokens as they arrive, then the whole reply once the stream closes. */
    public interface StreamSink {
        void onDelta(String text);

        void onDone(String full);

        void onError(String why);
    }

    /**
     * The same first provider, asked to stream. Chunks are handed over as they
     * arrive so she can start speaking while the model is still writing; if the
     * stream cannot open at all, the caller falls back to the ordinary path.
     */
    public void stream(final String heard, final StreamSink sink) {
        final String said = heard == null ? "" : heard.trim();
        if (said.isEmpty() || providers.isEmpty()) {
            sink.onError("no-provider");
            return;
        }
        io.submit(() -> {
            Provider provider = providers.get(0);
            HttpURLConnection connection = null;
            try {
                Map<String, Object> body = new LinkedHashMap<>();
                body.put("model", provider.model);
                body.put("messages", messages(said));
                body.put("temperature", 0.6);
                body.put("max_tokens", provider.maxTokens);
                body.put("stream", true);

                byte[] payload = Nxb.write(body).getBytes(StandardCharsets.UTF_8);
                connection = (HttpURLConnection) new URL(provider.url).openConnection();
                connection.setRequestMethod("POST");
                connection.setConnectTimeout(4000);
                connection.setReadTimeout((int) TOTAL_CAP_MS);
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                connection.setRequestProperty("Accept", "text/event-stream");
                if (!provider.key.isEmpty()) {
                    connection.setRequestProperty("Authorization", "Bearer " + provider.key);
                }
                OutputStream out = connection.getOutputStream();
                try {
                    out.write(payload);
                } finally {
                    out.close();
                }
                if (connection.getResponseCode() < 200 || connection.getResponseCode() >= 300) {
                    lastFailure = provider.name + ": http " + connection.getResponseCode();
                    sink.onError(lastFailure);
                    return;
                }
                BufferedReader reader = new BufferedReader(new InputStreamReader(
                        connection.getInputStream(), StandardCharsets.UTF_8));
                StringBuilder full = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    if (Sse.done(line)) break;
                    String delta = Sse.delta(line);
                    if (delta == null || delta.isEmpty()) continue;
                    full.append(delta);
                    sink.onDelta(delta);
                }
                reader.close();
                if (full.length() == 0) {
                    sink.onError("empty-stream");
                    return;
                }
                remember(said, full.toString());
                lastRoute = "model:" + provider.name + ":stream";
                sink.onDone(full.toString());
            } catch (Throwable broken) {
                lastFailure = shortReason(broken);
                sink.onError(lastFailure);
            } finally {
                if (connection != null) connection.disconnect();
            }
        });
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
        final String said = heard == null ? "" : heard.trim();
        if (said.isEmpty()) return fallback.reply(heard);
        // The router first: an action, a memory, the clock or the slogan is not a
        // model's job, and asking one would only make her slower and vaguer.
        Router.Kind kind = Router.classify(RulesBrain.normalize(said));
        if (kind != Router.Kind.QUESTION) {
            lastRoute = "rules:" + kind;
            return fallback.reply(heard);
        }
        if (!configured()) return fallback.reply(heard);

        inFlight = io.submit(() -> ask(said));
        try {
            Reply reply = inFlight.get(SILENT_WAIT_MS, TimeUnit.MILLISECONDS);
            if (reply != null) {
                remember(said, reply.text);
                lastRoute = "model:" + lastFailure;   // lastFailure names the provider that won
                return reply;
            }
            lastRoute = "rules:" + (lastFailure.isEmpty() ? "no-answer" : lastFailure);
            return fallback.reply(heard);
        } catch (TimeoutException slow) {
            inFlight.cancel(true);
            lastFailure = "timeout";
            lastRoute = "rules:timeout";
            return fallback.reply(heard);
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
        long deadline = System.currentTimeMillis() + TOTAL_CAP_MS;
        for (Provider provider : providers) {
            long left = deadline - System.currentTimeMillis();
            if (left < 500) break;                 // out of budget: stop, do not retry
            if (isKeyless(provider) && quota != null && quota.spent()) {
                // The allowance is gone for today: do not spend an attempt finding
                // that out again, and do not tell him about it.
                lastFailure = provider.name + ": quota";
                continue;
            }
            Reply reply = attempt(provider, heard, (int) Math.min(left, TOTAL_CAP_MS));
            if (reply != null) {
                if (isKeyless(provider) && quota != null) quota.recordUse();
                lastFailure = provider.name;      // which provider answered
                return reply;
            }
            lastFailure = provider.name + ": " + lastFailure;
        }
        return null;
    }

    /** One attempt at one provider. Never retried: a loop on a free tier is a ban. */
    private Reply attempt(Provider provider, String heard, int budgetMs) {
        HttpURLConnection connection = null;
        try {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", provider.model);
            body.put("messages", messages(heard));
            body.put("temperature", 0.7);
            body.put("max_tokens", provider.maxTokens);
            body.put("stream", false);

            byte[] payload = Nxb.write(body).getBytes(StandardCharsets.UTF_8);
            connection = (HttpURLConnection) new URL(provider.url).openConnection();
            connection.setRequestMethod("POST");
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(Math.max(1000, budgetMs));
            connection.setDoOutput(true);
            connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            if (!provider.key.isEmpty()) {
                connection.setRequestProperty("Authorization", "Bearer " + provider.key);
            }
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
                String error = drain(connection.getErrorStream());
                if (isKeyless(provider) && (status == 402
                        || error.contains("FREE_LIMIT") || error.contains("quota"))) {
                    // A first-class state, not a failure: the tier is spent for
                    // today, and she will not try again until it resets.
                    if (quota != null) quota.recordExhausted();
                    lastFailure = "quota";
                }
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

    private static String drain(InputStream in) {
        if (in == null) return "";
        try {
            return read(in);
        } catch (Exception ignored) {
            // the body of an error is not worth a second failure
            return "";
        }
    }

    /** A provider with no key is the free tier, and the only one with a daily cap. */
    private static boolean isKeyless(Provider provider) {
        return provider.key.isEmpty();
    }

    private static String shortReason(Throwable t) {
        String message = t.getMessage();
        if (message == null || message.isEmpty()) message = t.getClass().getSimpleName();
        return message.length() > 120 ? message.substring(0, 120) : message;
    }

    /** One Arabic sentence per failure, for the settings screen and the log. */
    public String failureSentence() {
        String reason = lastFailure == null ? "" : lastFailure.toLowerCase(java.util.Locale.ROOT);
        // The provider's name is prefixed onto the reason in a chain, so the code
        // is looked for anywhere in the string rather than at its start.
        if (reason.contains("401") || reason.contains("403")) {
            // Which key, not just "the server": a user key fails on his
            // deployment and only the master key works.
            return "المفتاح اللي عندي مرفوض. محتاجة المفتاح الرئيسي مش مفتاح المستخدم.";
        }
        if (reason.contains("429")) return "السيرفر مشغول دلوقتي.";
        if (reason.contains("http 4")) return "السيرفر رفض الطلب.";
        if (reason.contains("http 5")) return "السيرفر وقع.";
        if (reason.contains("timeout")) return "السيرفر اتأخر.";
        if (reason.contains("unknownhost") || reason.contains("connect")) return "مفيش نت.";
        if (reason.isEmpty()) return "";
        return "حصلت مشكلة في السيرفر.";
    }
}
