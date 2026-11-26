package com.miniwriter.llm;

public record ToolCall(String id, String name, String argumentsJson) {
}