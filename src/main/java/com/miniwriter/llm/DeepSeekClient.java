package com.miniwriter.llm;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.miniwriter.config.AppProps;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.TreeMap;
import java.util.function.Consumer;
import java.util.stream.Stream;

@Component
public class DeepSeekClient {

    private static final Logger log = LoggerFactory.getLogger(DeepSeekClient.class);
    private static final int MAX_RETRIES = 3;

    private final AppProps props;
    private final ObjectMapper mapper = new ObjectMapper();
    private final HttpClient http = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(10))
            .build();

    public DeepSeekClient(AppProps props) {
        this.props = props;
    }

    public boolean hasKey() {
        return props.apiKey() != null && !props.apiKey().isBlank();
    }

    public record Usage(long promptTokens, long completionTokens) {
        public Usage plus(Usage o) {
            return new Usage(promptTokens + o.promptTokens, completionTokens + o.completionTokens);
        }
    }

    public record AssistantResult(String content, List<ToolCall> toolCalls, Usage usage) {
    }

    public AssistantResult chatStream(List<ChatMessage> messages, List<ObjectNode> tools,
                                      Consumer<String> onToken, Consumer<String> onRetry)
            throws IOException, InterruptedException {
        ObjectNode body = baseBody(messages, true);
        if (tools != null && !tools.isEmpty()) {
            ArrayNode arr = body.putArray("tools");
            tools.forEach(arr::add);
            body.put("tool_choice", "auto");
        }
        body.putObject("stream_options").put("include_usage", true);

        IOException last = null;
        for (int attempt = 1; attempt <= MAX_RETRIES; attempt++) {
            boolean[] emitted = {false};
            try {
                return doStream(body, onToken, emitted);
            } catch (RetryableException e) {
                last = e;
                if (emitted[0] || attempt == MAX_RETRIES) break;
                String reason = e.getMessage();
                log.warn("DeepSeek retry {}/{}: {}", attempt, MAX_RETRIES, reason);
                if (onRetry != null) onRetry.accept(reason);
                Thread.sleep(1000L * (1L << (attempt - 1)));
            }
        }
        throw last != null ? last : new IOException("DeepSeek 调用失败");
    }

    public String complete(String systemPrompt, String userText, int maxTokens)
            throws IOException, InterruptedException {
        ObjectNode body = baseBody(List.of(ChatMessage.system(systemPrompt), ChatMessage.user(userText)), false);
        body.put("temperature", 0);
        body.put("max_tokens", maxTokens);
        HttpRequest req = request(body);
        HttpResponse<String> resp = http.send(req, HttpResponse.BodyHandlers.ofString());
        if (resp.statusCode() != 200) {
            throw new IOException("DeepSeek HTTP " + resp.statusCode() + ": " + truncate(resp.body(), 300));
        }
        JsonNode root = mapper.readTree(resp.body());
        return root.path("choices").path(0).path("message").path("content").asText("");
    }

    private AssistantResult doStream(ObjectNode body, Consumer<String> onToken, boolean[] emitted)
            throws IOException, InterruptedException {
        HttpRequest req = request(body);
        HttpResponse<Stream<String>> resp = http.send(req, HttpResponse.BodyHandlers.ofLines());
        if (resp.statusCode() != 200) {
            String err = resp.body().reduce("", (a, b) -> a + b);
            String msg = "HTTP " + resp.statusCode() + ": " + truncate(err, 300);
            if (resp.statusCode() == 429 || resp.statusCode() >= 500) throw new RetryableException(msg);
            throw new IOException("DeepSeek " + msg + "（请检查 API Key 与账户余额）");
        }
        StringBuilder content = new StringBuilder();
        TreeMap<Integer, String[]> tcAcc = new TreeMap<>(); // index -> [id, name, argsBuilder]
        Usage usage = new Usage(0, 0);
        try (Stream<String> lines = resp.body()) {
            var it = lines.iterator();
            while (it.hasNext()) {
                String line = it.next();
                if (!line.startsWith("data:")) continue;
                String data = line.substring(5).trim();
                if (data.equals("[DONE]")) break;
                JsonNode node;
                try {
                    node = mapper.readTree(data);
                } catch (IOException e) {
                    continue;
                }
                JsonNode u = node.path("usage");
                if (!u.isMissingNode() && !u.isNull()) {
                    usage = new Usage(u.path("prompt_tokens").asLong(0), u.path("completion_tokens").asLong(0));
                }
                JsonNode delta = node.path("choices").path(0).path("delta");
                String piece = delta.path("content").asText(null);
                if (piece != null && !piece.isEmpty()) {
                    content.append(piece);
                    emitted[0] = true;
                    if (onToken != null) onToken.accept(piece);
                }
                for (JsonNode tc : delta.path("tool_calls")) {
                    int idx = tc.path("index").asInt(0);
                    String[] acc = tcAcc.computeIfAbsent(idx, k -> new String[]{"", "", ""});
                    if (tc.hasNonNull("id")) acc[0] = tc.get("id").asText();
                    JsonNode fn = tc.path("function");
                    if (fn.hasNonNull("name")) acc[1] = fn.get("name").asText();
                    if (fn.hasNonNull("arguments")) {
                        acc[2] += fn.get("arguments").asText();
                        emitted[0] = true;
                    }
                }
            }
        }
        List<ToolCall> calls = new ArrayList<>();
        for (var e : tcAcc.entrySet()) {
            String[] acc = e.getValue();
            if (!acc[1].isEmpty()) {
                calls.add(new ToolCall(acc[0].isEmpty() ? "call_" + e.getKey() : acc[0], acc[1], acc[2]));
            }
        }
        return new AssistantResult(content.toString(), calls, usage);
    }

    private ObjectNode baseBody(List<ChatMessage> messages, boolean stream) {
        ObjectNode body = mapper.createObjectNode();
        body.put("model", props.model());
        body.put("temperature", props.temperature());
        body.put("stream", stream);
        ArrayNode arr = body.putArray("messages");
        for (ChatMessage m : messages) {
            ObjectNode mn = arr.addObject();
            mn.put("role", m.role());
            mn.put("content", m.content() == null ? "" : m.content());
            if (m.hasToolCalls()) {
                ArrayNode tcs = mn.putArray("tool_calls");
                for (ToolCall tc : m.toolCalls()) {
                    ObjectNode t = tcs.addObject();
                    t.put("id", tc.id());
                    t.put("type", "function");
                    ObjectNode fn = t.putObject("function");
                    fn.put("name", tc.name());
                    fn.put("arguments", tc.argumentsJson() == null ? "{}" : tc.argumentsJson());
                }
            }
            if (m.toolCallId() != null) mn.put("tool_call_id", m.toolCallId());
        }
        return body;
    }

    private HttpRequest request(ObjectNode body) throws IOException {
        return HttpRequest.newBuilder()
                .uri(URI.create(props.baseUrl() + "/chat/completions"))
                .timeout(Duration.ofSeconds(120))
                .header("Content-Type", "application/json")
                .header("Authorization", "Bearer " + props.apiKey())
                .POST(HttpRequest.BodyPublishers.ofString(mapper.writeValueAsString(body)))
                .build();
    }

    private static String truncate(String s, int n) {
        return s == null ? "" : (s.length() <= n ? s : s.substring(0, n) + "…");
    }

    private static class RetryableException extends IOException {
        RetryableException(String msg) {
            super(msg);
        }
    }
}