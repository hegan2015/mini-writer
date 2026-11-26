package com.miniwriter.agent;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.miniwriter.config.AppProps;
import com.miniwriter.llm.DeepSeekClient;
import com.miniwriter.llm.ToolCall;
import com.miniwriter.memory.MemoryService;
import com.miniwriter.skills.SkillsLoader;
import com.miniwriter.tools.ToolRegistry;
import com.miniwriter.tools.ToolResult;
import com.miniwriter.trace.TraceLogger;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Map;

@Component
public class AgentLoop {

    private static final Logger log = LoggerFactory.getLogger(AgentLoop.class);
    private static final int FAILURE_BREAKER = 3;

    private final AppProps props;
    private final DeepSeekClient client;
    private final ContextManager ctx;
    private final ToolRegistry tools;
    private final SkillsLoader skills;
    private final MemoryService memory;
    private final PhaseGate phaseGate;
    private final TraceLogger trace;
    private final ObjectMapper mapper = new ObjectMapper();
    private final Object lock = new Object();

    public AgentLoop(AppProps props, DeepSeekClient client, ContextManager ctx, ToolRegistry tools,
                     SkillsLoader skills, MemoryService memory, PhaseGate phaseGate, TraceLogger trace) {
        this.props = props;
        this.client = client;
        this.ctx = ctx;
        this.tools = tools;
        this.skills = skills;
        this.memory = memory;
        this.phaseGate = phaseGate;
        this.trace = trace;
    }

    public void run(String userText, AgentEventListener l) {
        synchronized (lock) {
            long promptTokens = 0, completionTokens = 0;
            int round = 0;
            try {
                ctx.addUser(userText);
                tools.resetRepeatDetection();
                int consecutiveFailures = 0;

                for (round = 1; round <= props.maxRounds(); round++) {
                    int[] compressed = ctx.compressIfNeeded();
                    if (compressed != null) l.onCompressed(compressed[0], compressed[1]);

                    DeepSeekClient.AssistantResult res = client.chatStream(
                            ctx.messages(buildSystemPrompt()), tools.schemas(),
                            l::onToken, l::onRetry);
                    promptTokens += res.usage().promptTokens();
                    completionTokens += res.usage().completionTokens();
                    ctx.addAssistant(res.content(), res.toolCalls());

                    if (res.toolCalls().isEmpty()) {
                        l.onDone(promptTokens, completionTokens, round);
                        return;
                    }

                    for (ToolCall tc : res.toolCalls()) {
                        l.onToolCall(round, tc);
                        boolean repeat = tools.isRepeat(tc);
                        long t0 = System.currentTimeMillis();
                        ToolResult r = tools.execute(tc);
                        long ms = System.currentTimeMillis() - t0;
                        String resultText = r.text();
                        if (repeat) {
                            resultText += "\n[提醒] 这次调用与之前完全相同，结果不会变化。请基于已有结果推进任务，不要原地重复。";
                        }
                        trace.log(round, tc.name(), parseArgs(tc.argumentsJson()), r.ok(), resultText, ms);
                        l.onToolResult(round, tc.name(), r.ok(), resultText, ms);
                        ctx.addTool(tc.id(), resultText);
                        if (r.ok() && "set_phase".equals(tc.name())) {
                            l.onPhase(phaseGate.current().name());
                        }
                        if (r.ok()) {
                            consecutiveFailures = 0;
                        } else if (++consecutiveFailures >= FAILURE_BREAKER) {
                            l.onError("连续 " + FAILURE_BREAKER + " 次工具失败，已停止。最后错误：" + r.text());
                            return;
                        }
                    }
                }

                // 轮次上限：强制收敛（不带工具，只能文本收稿）
                ctx.addUser("[系统] 已达本轮工具调用上限。请基于当前已产出的文件，直接给出最终回答：说明完成了什么、文件清单、遗留问题。不要再调用工具。");
                DeepSeekClient.AssistantResult fin = client.chatStream(
                        ctx.messages(buildSystemPrompt()), List.of(), l::onToken, l::onRetry);
                promptTokens += fin.usage().promptTokens();
                completionTokens += fin.usage().completionTokens();
                ctx.addAssistant(fin.content(), null);
                l.onDone(promptTokens, completionTokens, round - 1);
            } catch (Exception e) {
                log.error("AgentLoop 异常", e);
                l.onError("任务中断：" + e.getMessage());
            }
        }
    }

    public void reset() {
        synchronized (lock) {
            ctx.reset();
            phaseGate.reset();
            tools.resetRepeatDetection();
        }
    }

    private String buildSystemPrompt() {
        String mem = memory.read();
        return """
                你是 MiniWriter，一个专业的中文写作 Agent。你通过工具把交付物写成工作区里的真实文件，而不是把全文贴在聊天里。

                ## 工作纪律
                1. 理解用户需求后，若匹配某个技能的触发场景，先 load_skill 加载规范正文，再按规范工作。
                2. 涉及已有文件的内容必须先 read_file，禁止凭记忆复述或臆造文件内容。
                3. 标准流程：理解需求 → set_phase(OUTLINE) 并写大纲文件 → set_phase(DRAFT) 写稿件 → 按技能的缺陷清单自查（read_skill_resource）→ set_phase(FINAL)。简单请求（如问答、小修改）不必走全流程。
                4. 修改已有稿件：先 read_file，改完 write_file 整体写回。
                5. 用户表达稳定的风格偏好时，用 update_memory 记录；一次性任务要求不要记。
                6. 最终回复保持简短：说明完成了什么、文件名、字数、遗留问题。不要把稿件全文贴出来。
                7. 工具报错时按错误提示的下一步行动，不要原样重试。

                ## %s

                ## 长期记忆维护
                以下是跨会话的长期记忆，工作时必须遵循其中的用户偏好：
                %s

                ## 当前阶段
                %s（用 set_phase 申报推进，只能前进或停留）
                """.formatted(
                skills.metadataPrompt(),
                mem.isBlank() ? "（暂无记忆）" : mem,
                phaseGate.current().name());
    }

    private Map<String, Object> parseArgs(String json) {
        try {
            @SuppressWarnings("unchecked")
            Map<String, Object> m = mapper.readValue(json == null || json.isBlank() ? "{}" : json, Map.class);
            m.replaceAll((k, v) -> v instanceof String s && s.length() > 200 ? s.substring(0, 200) + "…" : v);
            return m;
        } catch (Exception e) {
            return Map.of("raw", json == null ? "" : json);
        }
    }
}