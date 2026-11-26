package com.miniwriter.agent;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.miniwriter.config.AppProps;
import com.miniwriter.llm.ChatMessage;
import com.miniwriter.llm.DeepSeekClient;
import com.miniwriter.llm.ToolCall;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

@Component
public class ContextManager {

    private static final Logger log = LoggerFactory.getLogger(ContextManager.class);
    private static final int KEEP_RECENT = 6;

    private final AppProps props;
    private final DeepSeekClient client;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Path sessionFile;
    private final List<ChatMessage> history = new ArrayList<>();

    public ContextManager(AppProps props, DeepSeekClient client) {
        this.props = props;
        this.client = client;
        this.sessionFile = Path.of(props.workspace()).toAbsolutePath().normalize().resolve("session.jsonl");
        load();
    }

    public synchronized void addUser(String text) {
        add(ChatMessage.user(text));
    }

    public synchronized void addAssistant(String content, List<ToolCall> toolCalls) {
        add(ChatMessage.assistant(content, toolCalls));
    }

    public synchronized void addTool(String toolCallId, String text) {
        add(ChatMessage.tool(toolCallId, text));
    }

    public synchronized List<ChatMessage> messages(String systemPrompt) {
        List<ChatMessage> out = new ArrayList<>();
        out.add(ChatMessage.system(systemPrompt));
        out.addAll(history);
        return out;
    }

    public synchronized int estimateTokens() {
        int chars = 0;
        for (ChatMessage m : history) chars += m.charCount();
        return chars / 2;
    }

    /** 超阈值压缩。返回 [压缩前估算, 压缩后估算]，未触发返回 null。 */
    public synchronized int[] compressIfNeeded() throws IOException, InterruptedException {
        int before = estimateTokens();
        if (before <= props.compressThreshold() || history.size() <= KEEP_RECENT + 2) return null;

        int cut = history.size() - KEEP_RECENT;
        // 不把 assistant(tool_calls) 与 tool 结果拆开：tool 消息必须跟随其 assistant
        while (cut > 0 && "tool".equals(history.get(cut).role())) cut--;
        if (cut <= 0) return null;

        List<ChatMessage> old = new ArrayList<>(history.subList(0, cut));
        StringBuilder render = new StringBuilder();
        for (ChatMessage m : old) {
            render.append('[').append(m.role()).append("] ");
            String c = m.content() == null ? "" : m.content();
            render.append(c.length() > 1500 ? c.substring(0, 1500) + "…" : c);
            if (m.hasToolCalls()) {
                for (ToolCall tc : m.toolCalls()) render.append(" (调用 ").append(tc.name()).append(')');
            }
            render.append('\n');
        }
        String summary = client.complete(
                "你是会话压缩器。把下面的写作任务会话历史压缩成一段摘要，必须保留：任务需求与约束、大纲关键决策、已产出文件清单、用户偏好与否决意见、未完成的待办。丢弃过程性噪音。直接输出摘要正文。",
                render.toString(), 800);
        history.subList(0, cut).clear();
        history.add(0, ChatMessage.user("[早前会话摘要] " + summary));
        int after = estimateTokens();
        log.info("上下文压缩: {} -> {} (估算 token)", before, after);
        return new int[]{before, after};
    }

    public synchronized void reset() {
        history.clear();
        try {
            Files.deleteIfExists(sessionFile);
        } catch (IOException e) {
            log.warn("清空会话文件失败", e);
        }
    }

    private void add(ChatMessage m) {
        history.add(m);
        persist(m);
    }

    private void persist(ChatMessage m) {
        try {
            Files.createDirectories(sessionFile.getParent());
            ObjectNode n = mapper.createObjectNode();
            n.put("role", m.role());
            n.put("content", m.content() == null ? "" : m.content());
            if (m.hasToolCalls()) {
                ArrayNode tcs = n.putArray("tool_calls");
                for (ToolCall tc : m.toolCalls()) {
                    ObjectNode t = tcs.addObject();
                    t.put("id", tc.id());
                    t.put("name", tc.name());
                    t.put("arguments", tc.argumentsJson());
                }
            }
            if (m.toolCallId() != null) n.put("tool_call_id", m.toolCallId());
            Files.writeString(sessionFile, mapper.writeValueAsString(n) + "\n",
                    StandardOpenOption.CREATE, StandardOpenOption.APPEND);
        } catch (IOException e) {
            log.warn("会话落盘失败", e);
        }
    }

    private void load() {
        if (!Files.isRegularFile(sessionFile)) return;
        try (Stream<String> lines = Files.lines(sessionFile)) {
            lines.forEach(line -> {
                try {
                    JsonNode n = mapper.readTree(line);
                    String role = n.path("role").asText();
                    String content = n.path("content").asText("");
                    List<ToolCall> tcs = null;
                    if (n.has("tool_calls")) {
                        tcs = new ArrayList<>();
                        for (JsonNode t : n.get("tool_calls")) {
                            tcs.add(new ToolCall(t.path("id").asText(), t.path("name").asText(),
                                    t.path("arguments").asText("{}")));
                        }
                    }
                    String tcId = n.hasNonNull("tool_call_id") ? n.get("tool_call_id").asText() : null;
                    history.add(new ChatMessage(role, content, tcs, tcId));
                } catch (IOException e) {
                    log.warn("跳过损坏的会话记录");
                }
            });
            log.info("已恢复会话历史 {} 条", history.size());
        } catch (IOException e) {
            log.warn("读取会话文件失败", e);
        }
    }
}