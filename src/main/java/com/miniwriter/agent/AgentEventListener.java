package com.miniwriter.agent;

import com.miniwriter.llm.ToolCall;

import java.util.Map;

public interface AgentEventListener {
    void onToken(String text);

    void onToolCall(int round, ToolCall call);

    void onToolResult(int round, String tool, boolean ok, String text, long ms);

    void onPhase(String phase);

    void onCompressed(int before, int after);

    void onRetry(String reason);

    void onError(String message);

    void onDone(long promptTokens, long completionTokens, int rounds);
}