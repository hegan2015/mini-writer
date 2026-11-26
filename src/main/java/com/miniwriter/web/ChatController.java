package com.miniwriter.web;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miniwriter.agent.AgentEventListener;
import com.miniwriter.agent.AgentLoop;
import com.miniwriter.llm.DeepSeekClient;
import com.miniwriter.llm.ToolCall;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.servlet.mvc.method.annotation.SseEmitter;

import java.io.IOException;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

@RestController
@RequestMapping("/api")
public class ChatController {

    private final AgentLoop agentLoop;
    private final DeepSeekClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private final ExecutorService executor = Executors.newCachedThreadPool();
    private final AtomicBoolean busy = new AtomicBoolean(false);

    public ChatController(AgentLoop agentLoop, DeepSeekClient client) {
        this.agentLoop = agentLoop;
        this.client = client;
    }

    public boolean isBusy() {
        return busy.get();
    }

    @PostMapping("/chat")
    public Object chat(@RequestBody Map<String, String> body) {
        String message = body.getOrDefault("message", "").strip();
        if (message.isEmpty()) {
            return ResponseEntity.badRequest().body(Map.of("error", "消息不能为空"));
        }
        if (!client.hasKey()) {
            return ResponseEntity.status(503).body(Map.of("error",
                    "未配置 DEEPSEEK_API_KEY。请用环境变量注入后重启：DEEPSEEK_API_KEY=sk-xxx ./mvnw spring-boot:run"));
        }
        if (!busy.compareAndSet(false, true)) {
            return ResponseEntity.status(409).body(Map.of("error", "上一个任务还在进行中，请等它完成"));
        }

        SseEmitter emitter = new SseEmitter(600_000L);
        emitter.onCompletion(() -> busy.set(false));
        emitter.onTimeout(() -> busy.set(false));
        emitter.onError(e -> busy.set(false));

        executor.submit(() -> {
            try {
                agentLoop.run(message, new SseListener(emitter));
            } finally {
                busy.set(false);
                emitter.complete();
            }
        });
        return emitter;
    }

    private void send(SseEmitter emitter, String event, Object data) {
        try {
            emitter.send(SseEmitter.event().name(event)
                    .data(mapper.writeValueAsString(data), MediaType.APPLICATION_JSON));
        } catch (IOException | IllegalStateException e) {
            throw new ClientGoneException();
        }
    }

    private static class ClientGoneException extends RuntimeException {
    }

    private class SseListener implements AgentEventListener {
        private final SseEmitter emitter;

        SseListener(SseEmitter emitter) {
            this.emitter = emitter;
        }

        @Override
        public void onToken(String text) {
            send(emitter, "token", Map.of("text", text));
        }

        @Override
        public void onToolCall(int round, ToolCall call) {
            String args = call.argumentsJson() == null ? "{}" : call.argumentsJson();
            send(emitter, "tool_call", Map.of("round", round, "tool", call.name(),
                    "args", args.length() > 400 ? args.substring(0, 400) + "…" : args));
        }

        @Override
        public void onToolResult(int round, String tool, boolean ok, String text, long ms) {
            send(emitter, "tool_result", Map.of("round", round, "tool", tool, "ok", ok,
                    "text", text.length() > 400 ? text.substring(0, 400) + "…" : text, "ms", ms));
        }

        @Override
        public void onPhase(String phase) {
            send(emitter, "phase", Map.of("phase", phase));
        }

        @Override
        public void onCompressed(int before, int after) {
            send(emitter, "compressed", Map.of("before", before, "after", after));
        }

        @Override
        public void onRetry(String reason) {
            send(emitter, "retry", Map.of("reason", reason));
        }

        @Override
        public void onError(String message) {
            send(emitter, "error", Map.of("message", message));
        }

        @Override
        public void onDone(long promptTokens, long completionTokens, int rounds) {
            send(emitter, "done", Map.of("tokens",
                    Map.of("prompt", promptTokens, "completion", completionTokens), "rounds", rounds));
        }
    }
}