package llmnpc.brain;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/** OpenAI-compatible chat client (brain/llm.py). Blocking; the brain calls it off its loop. */
public final class Llm {
    private Llm() {}

    public static final class LLMError extends Exception {
        public LLMError(String message) {
            super(message);
        }
    }

    public record Reply(String text, Long promptTokens, Long completionTokens, Long cachedTokens, Double cost) {}

    public interface Client {
        Reply complete(String system, String user, Double timeoutS, boolean plain, Consumer<String> onText) throws LLMError;

        String model();
    }

    static final int MOST_TOKENS = 4000;

    public static boolean isOpenRouter(String baseUrl) {
        return baseUrl.contains("openrouter.ai");
    }

    /**
     * A client for this endpoint. effort: "default", "none", "minimal" or "low". OpenRouter takes any of them in its
     * own "reasoning" setting; elsewhere it is the standard "reasoning_effort", whose words differ by model, so the
     * nearest ones follow in case the first is refused.
     */
    public static OpenAICompatible client(String baseUrl, String model, String apiKey, double timeoutS, int maxTokens, double temperature,
                                          String effort, boolean fastest) {
        Map<String, Object> extra = new LinkedHashMap<>();
        boolean chosen = effort != null && !effort.isBlank() && !effort.equals("default");
        if (isOpenRouter(baseUrl)) {
            if (chosen) extra.put("reasoning", Py.dict("effort", effort));
            if (fastest) extra.put("provider", Py.dict("sort", "latency"));
        }
        OpenAICompatible client = new OpenAICompatible(baseUrl, model, apiKey, timeoutS, maxTokens, temperature, extra);
        if (chosen && !isOpenRouter(baseUrl)) {
            // DeepSeek takes "minimal" and thinks at length all the same; "none" is its quick one.
            client.efforts.addAll(effort.equals("low") ? List.of("low")
                : effort.equals("none") || baseUrl.contains("deepseek.com") ? List.of("none", "minimal", "low")
                : List.of("minimal", "none", "low"));
        }
        return client;
    }

    public static final class OpenAICompatible implements Client {
        final String url;
        final Map<String, Object> extra;
        final String model;
        final String apiKey;
        final double timeoutS;
        int maxTokens;
        final double temperature;
        boolean sendTemperature = true;
        // How long it may think, as the OpenAI standard writes it, best first; the first is sent. Empty: not sent.
        final List<String> efforts = new ArrayList<>();
        String tokenParam = "max_tokens";
        boolean jsonMode = true;
        boolean stream = true;
        boolean cacheMarker = true;
        boolean usageReport;
        private final HttpClient http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(10)).build();

        public OpenAICompatible(String baseUrl, String model, String apiKey, double timeoutS, int maxTokens, double temperature,
                                Map<String, Object> extra) {
            this.url = Py.rstrip(baseUrl, "/") + "/chat/completions";
            this.extra = new LinkedHashMap<>(extra == null ? Map.of() : extra);
            this.model = model;
            this.apiKey = apiKey == null ? "" : apiKey;
            this.timeoutS = timeoutS;
            this.maxTokens = maxTokens;
            this.temperature = temperature;
            this.usageReport = baseUrl.contains("openrouter.ai");
        }

        @Override
        public String model() {
            return model;
        }

        Map<String, Object> body(List<Object> messages, boolean plain) {
            Map<String, Object> body = new LinkedHashMap<>();
            body.put("model", model);
            body.put("messages", messages);
            if (sendTemperature) body.put("temperature", temperature);
            body.put(tokenParam, (long) maxTokens);
            body.putAll(extra);
            if (!efforts.isEmpty()) body.put("reasoning_effort", efforts.get(0));
            if (jsonMode && !plain) body.put("response_format", Py.dict("type", "json_object"));
            if (usageReport) body.put("usage", Py.dict("include", true));
            return body;
        }

        private Map<String, Object> systemMessage(String system, boolean plain) {
            if (!cacheMarker || plain) return Py.dict("role", "system", "content", system);
            return Py.dict("role", "system", "content",
                List.of(Py.dict("type", "text", "text", system, "cache_control", Py.dict("type", "ephemeral"))));
        }

        @Override
        public Reply complete(String system, String user, Double timeout, boolean plain, Consumer<String> onText) throws LLMError {
            return ask(() -> List.of(systemMessage(system, plain), Py.dict("role", "user", "content", user)), timeout, plain, onText);
        }

        /**
         * Services differ in what they take (tried on the real ones, 2026-12-25): a refusal names the setting, that
         * one is left out or changed, and the client keeps what it learned for the calls after.
         */
        public Reply ask(java.util.function.Supplier<List<Object>> messages, Double timeout, boolean plain, Consumer<String> onText)
                throws LLMError {
            double wait = timeout != null ? timeout : timeoutS;
            Map<String, Object> data = null;
            for (int attempt = 0; attempt < 14; attempt++) {
                Map<String, Object> body = body(messages.get(), plain);
                if (onText != null && stream) body.put("stream", true);
                Object[] answer = post(body, wait, onText);
                int code = (Integer) answer[0];
                if (code < 400) {
                    data = Py.map(answer[1]);
                    // A model that thinks first can spend the whole allowance on it and stop in mid-sentence.
                    if (cutShort(data) && maxTokens < MOST_TOKENS) {
                        Log.info("llm", model + " ran out of its " + maxTokens + " tokens, asking again with " + MOST_TOKENS);
                        maxTokens = MOST_TOKENS;
                        continue;
                    }
                    break;
                }
                String detail = Py.cut(String.valueOf(answer[1]), 300);
                String left = code == 400 || code == 422 ? adapt(detail, body, plain) : null;
                if (left == null) throw new LLMError("HTTP " + code + ": " + detail);
                Log.info("llm", "endpoint refused " + left + ", retrying: " + detail);
            }
            if (data == null) throw new LLMError("endpoint refused every request shape");
            String text;
            try {
                Map<String, Object> message = Py.map(Py.map(Py.list(data.get("choices")).get(0)).get("message"));
                text = textOf(message.get("content"));
            } catch (RuntimeException exc) {
                throw new LLMError("unexpected response shape: " + Py.cut(String.valueOf(data), 200));
            }
            Map<String, Object> usage = Py.map(data.get("usage"));
            if (usage == null) usage = Map.of();
            Map<String, Object> details = Py.map(usage.get("prompt_tokens_details"));
            Long cached = details != null && details.get("cached_tokens") instanceof Number n ? n.longValue() : null;
            return new Reply(text, asLong(usage.get("prompt_tokens")), asLong(usage.get("completion_tokens")), cached,
                usage.get("cost") instanceof Number c ? c.doubleValue() : null);
        }

        /** Changes the one setting a refusal is about; its name, or null when there is nothing left to change. */
        private String adapt(String detail, Map<String, Object> body, boolean plain) {
            String d = detail.toLowerCase();
            if (d.contains("api key") || d.contains("api_key") || d.contains("credit balance")) return null;
            boolean json = body.containsKey("response_format");
            boolean marked = cacheMarker && !plain;
            if (tokenParam.equals("max_tokens") && d.contains("max_completion_tokens")) {
                tokenParam = "max_completion_tokens";
                return "max_tokens";
            }
            for (String key : new ArrayList<>(extra.keySet())) {
                if (detail.contains(key)) {
                    extra.remove(key);
                    return key;
                }
            }
            if (!efforts.isEmpty() && (d.contains("reasoning") || d.contains("thinking") || d.contains("effort"))) {
                return "reasoning effort " + efforts.remove(0);
            }
            if (sendTemperature && d.contains("temperature")) {
                sendTemperature = false;
                return "temperature";
            }
            if (json && (d.contains("response_format") || d.contains("json"))) {
                jsonMode = false;
                return "JSON mode";
            }
            if (usageReport && d.contains("usage")) {
                usageReport = false;
                return "usage";
            }
            if (Boolean.TRUE.equals(body.get("stream")) && d.contains("stream")) {
                stream = false;
                return "streaming";
            }
            if (marked) {   // also refused as "content must be a string"
                cacheMarker = false;
                return "the cache marker";
            }
            // It names nothing known: the rest goes one by one.
            if (json) {
                jsonMode = false;
                return "JSON mode";
            }
            if (!efforts.isEmpty()) {
                efforts.clear();
                return "reasoning effort";
            }
            return null;
        }

        private static boolean cutShort(Map<String, Object> data) {
            try {
                return "length".equals(Py.map(Py.list(data.get("choices")).get(0)).get("finish_reason"));
            } catch (RuntimeException exc) {
                return false;
            }
        }

        static Long asLong(Object o) {
            return o instanceof Number n ? n.longValue() : null;
        }

        /** {status code, parsed reply or error text}. */
        private Object[] post(Map<String, Object> body, double timeout, Consumer<String> onText) throws LLMError {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(url))
                .timeout(Duration.ofMillis((long) (timeout * 1000)))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(Py.dumps(body), StandardCharsets.UTF_8));
            if (!apiKey.isEmpty()) request.header("Authorization", "Bearer " + apiKey);
            HttpResponse<InputStream> response;
            try {
                response = http.send(request.build(), HttpResponse.BodyHandlers.ofInputStream());
            } catch (java.io.IOException exc) {
                throw new LLMError(exc.getClass().getSimpleName() + ": " + exc.getMessage());
            } catch (InterruptedException exc) {
                Thread.currentThread().interrupt();
                throw new LLMError("InterruptedException: " + exc.getMessage());
            }
            InputStream in = response.body();
            // A stalled reply must not hold her for ever: the stream is closed after the time allowed.
            AtomicBoolean done = new AtomicBoolean(false);
            Thread watchdog = new Thread(() -> {
                try {
                    Thread.sleep((long) (timeout * 2000));
                    if (!done.get()) in.close();
                } catch (Exception ignored) {
                    // finished first
                }
            }, "llmnpc-llm-watchdog");
            watchdog.setDaemon(true);
            watchdog.start();
            try {
                if (response.statusCode() >= 400) {
                    return new Object[]{response.statusCode(), new String(in.readAllBytes(), StandardCharsets.UTF_8)};
                }
                String type = response.headers().firstValue("Content-Type").orElse("");
                if (Boolean.TRUE.equals(body.get("stream")) && type.contains("event-stream")) {
                    return new Object[]{response.statusCode(), readStream(in, onText)};
                }
                return new Object[]{response.statusCode(), Py.loads(new String(in.readAllBytes(), StandardCharsets.UTF_8))};
            } catch (java.io.IOException | IllegalArgumentException exc) {
                throw new LLMError(exc.getClass().getSimpleName() + ": " + exc.getMessage());
            } finally {
                done.set(true);
                watchdog.interrupt();
            }
        }
    }

    /** The words of a reply: plain text, or a list of parts (Mistral's thinking models), of which only the text counts. */
    static String textOf(Object content) {
        if (content == null) return "";
        if (!(content instanceof List<?> parts)) return String.valueOf(content);
        StringBuilder out = new StringBuilder();
        for (Object part : parts) {
            if (part instanceof String s) out.append(s);
            else if (part instanceof Map<?, ?> m && "text".equals(m.get("type")) && m.get("text") != null) out.append(m.get("text"));
        }
        return out.toString();
    }

    /** Server-sent events into the same shape as a plain reply. */
    static Map<String, Object> readStream(InputStream in, Consumer<String> onText) throws java.io.IOException, LLMError {
        StringBuilder text = new StringBuilder();
        Object usage = new LinkedHashMap<>();
        Object finish = null;
        BufferedReader reader = new BufferedReader(new InputStreamReader(in, StandardCharsets.UTF_8));
        String raw;
        while ((raw = reader.readLine()) != null) {
            String line = Py.strip(raw);
            if (!line.startsWith("data:")) continue;
            String payload = Py.strip(line.substring(5));
            if (payload.equals("[DONE]")) break;
            Map<String, Object> chunk = Py.map(Py.loads(payload));
            if (chunk == null) continue;
            if (Py.truthy(chunk.get("error"))) throw new LLMError("stream error: " + Py.cut(String.valueOf(chunk.get("error")), 200));
            if (Py.truthy(chunk.get("usage"))) usage = chunk.get("usage");
            List<Object> choices = Py.list(chunk.get("choices"));
            if (choices == null) continue;
            for (Object c : choices) {
                if (Py.map(c).get("finish_reason") != null) finish = Py.map(c).get("finish_reason");
                Map<String, Object> delta = Py.map(Py.map(c).get("delta"));
                String piece = delta == null ? "" : textOf(delta.get("content"));
                if (!piece.isEmpty()) {
                    text.append(piece);
                    if (onText != null) onText.accept(text.toString());
                }
            }
        }
        Map<String, Object> out = new LinkedHashMap<>();
        out.put("choices", List.of(Py.dict("message", Py.dict("content", text.toString()), "finish_reason", finish)));
        out.put("usage", usage);
        return out;
    }

    /** The main model, and a second one for when it fails. */
    public static final class Fallback implements Client {
        final Client primary, backup;
        public int backupUsed = 0;

        public Fallback(Client primary, Client backup) {
            this.primary = primary;
            this.backup = backup;
        }

        @Override
        public String model() {
            return primary.model();
        }

        @Override
        public Reply complete(String system, String user, Double timeoutS, boolean plain, Consumer<String> onText) throws LLMError {
            try {
                return primary.complete(system, user, timeoutS, plain, onText);
            } catch (LLMError exc) {
                Log.warn("llm", primary.model() + " failed (" + exc.getMessage() + "); asking " + backup.model());
                backupUsed++;
                return backup.complete(system, user, timeoutS, plain, onText);
            }
        }
    }

    private static final java.util.regex.Pattern FACE_SO_FAR = java.util.regex.Pattern.compile("\"face\"\\s*:\\s*\"([a-zA-Z]+)\"");

    /** The "face" value from a reply that may still be arriving, once it is complete; "" before. */
    public static String faceSoFar(String reply) {
        var m = FACE_SO_FAR.matcher(reply);
        return m.find() ? Contract.face(m.group(1)) : "";
    }

    /** The "say" value from a reply that may still be arriving, unescaped. */
    public static String spokenSoFar(String reply) {
        int start = reply.indexOf("\"say\"");
        if (start < 0) return "";
        int colon = reply.indexOf(':', start + 5);
        int quote = colon >= 0 ? reply.indexOf('"', colon + 1) : -1;
        if (quote < 0 || !Py.strip(reply.substring(colon + 1, quote)).isEmpty()) return "";
        StringBuilder out = new StringBuilder();
        int i = quote + 1;
        while (i < reply.length()) {
            char c = reply.charAt(i);
            if (c == '"') break;
            if (c == '\\') {
                if (i + 1 >= reply.length()) break;
                char following = reply.charAt(i + 1);
                if (following == 'u') {
                    if (i + 6 > reply.length()) break;
                    out.append((char) Integer.parseInt(reply.substring(i + 2, i + 6), 16));
                    i += 6;
                    continue;
                }
                out.append(switch (following) {
                    case 'n', 't' -> ' ';
                    default -> following;
                });
                i += 2;
                continue;
            }
            out.append(c);
            i++;
        }
        return out.toString();
    }

    /** No network. Keyword matching, for checking the game link without an API. */
    public static final class Stub implements Client {
        @Override
        public String model() {
            return "stub";
        }

        @Override
        public Reply complete(String system, String user, Double timeoutS, boolean plain, Consumer<String> onText) {
            if (plain) return new Reply("", null, null, null, null);
            String[] parts = user.split("player said:", -1);
            String heard = parts[parts.length - 1].toLowerCase();
            Object plan;
            String say;
            if (heard.contains("wait") || heard.contains("stay") || heard.contains("stop") || heard.contains("hold")) {
                plan = List.of(Py.dict("module", "wait"));
                say = "Holding here.";
            } else if (heard.contains("north")) {
                plan = List.of(Py.dict("module", "move_dir", "params", Py.dict("direction", "north", "tiles", 8L)));
                say = "Heading north.";
            } else if (heard.contains("here") || heard.contains("come")) {
                plan = List.of(Py.dict("module", "move_to", "target", "P1"));
                say = "On my way.";
            } else if (heard.contains("sit") || heard.contains("rest")) {
                plan = List.of(Py.dict("module", "rest"));
                say = "Taking a seat.";
            } else {
                plan = List.of(Py.dict("module", "follow", "target", "P1"));
                say = "With you.";
            }
            return new Reply(Py.dumps(Py.dict("v", 1L, "say", say, "plan", plan)), null, null, null, null);
        }
    }
}
