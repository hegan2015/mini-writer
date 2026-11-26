package com.miniwriter.llm;

import java.util.List;

public record ChatMessage(String role, String content, List<ToolCall> toolCalls, String toolCallId) {

    public static ChatMessage system(String content) {
        return new ChatMessage("system", content, null, null);
    }

    public static ChatMessage user(String content) {
        return new ChatMessage("user", content, null, null);
    }

    public static ChatMessage assistant(String content, List<ToolCall> toolCalls) {
        return new ChatMessage("assistant", content, toolCalls, null);
    }

    public static ChatMessage tool(String toolCallId, String content) {
        return new ChatMessage("tool", content, null, toolCallId);
    }

    public boolean hasToolCalls() {
        return toolCalls != null && !toolCalls.isEmpty();
    }

    public int charCount() {
        int n = content == null ? 0 : content.length();
        if (toolCalls != null) {
            for (ToolCall tc : toolCalls) {
                n += tc.name().length() + (tc.argumentsJson() == null ? 0 : tc.argumentsJson().length());
            }
        }
        return n;
    }
}